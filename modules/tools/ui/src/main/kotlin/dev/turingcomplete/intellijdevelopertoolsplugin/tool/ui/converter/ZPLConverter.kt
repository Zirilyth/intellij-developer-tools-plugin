package dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.converter

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.AlignY
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.RightGap
import com.intellij.ui.dsl.builder.RowLayout
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.whenStateChangedFromUi
import com.intellij.util.Alarm
import com.intellij.util.ui.JBUI
import dev.turingcomplete.intellijdevelopertoolsplugin.common.not
import dev.turingcomplete.intellijdevelopertoolsplugin.settings.DeveloperToolConfiguration
import dev.turingcomplete.intellijdevelopertoolsplugin.settings.DeveloperToolConfiguration.PropertyType.INPUT
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.base.DeveloperUiTool
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.base.DeveloperUiToolContext
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.base.DeveloperUiToolFactory
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.base.DeveloperUiToolPresentation
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.common.AdvancedEditor
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.common.ErrorHolder
import java.awt.Color
import java.awt.Container
import java.awt.Graphics
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.Objects
import javax.imageio.ImageIO
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class ZPLConverter(
  private val context: DeveloperUiToolContext,
  private val configuration: DeveloperToolConfiguration,
  private val project: Project?,
  parentDisposable: Disposable,
) : DeveloperUiTool(parentDisposable) {
  // -- Properties ---------------------------------------------------------- //

  private var liveGeneration = configuration.register("liveGeneration", true)
  private var zplText = configuration.register("zplText", "", INPUT)

  private val zplEditor by lazy {
    AdvancedEditor(
      id = "zplInput",
      context = context,
      configuration = configuration,
      project = project,
      title = "ZPL",
      editorMode = AdvancedEditor.EditorMode.INPUT,
      parentDisposable = parentDisposable,
      textProperty = zplText,
      supportsExpand = true,
    )
      .onTextChangeFromUi { generate() }
  }

  private val contentErrorHolder = ErrorHolder()
  private val generateAlarm by lazy { Alarm(parentDisposable) }
  private val drawPanel by lazy { DrawPanel() }

  // -- Initialization ------------------------------------------------------ //
  // -- Exported Methods ----------------------------------------------------- //

  override fun Panel.buildUi() {
    row {
      cell(zplEditor.component)
        .validationOnApply(zplEditor.bindValidator(contentErrorHolder.asValidation()))
        .validationRequestor(DUMMY_DIALOG_VALIDATION_REQUESTOR)
        .align(Align.FILL)
    }
      .layout(RowLayout.INDEPENDENT)

    row {
      checkBox("Live generation")
        .bindSelected(liveGeneration)
        .whenStateChangedFromUi { if (it) generate() }
        .gap(RightGap.SMALL)

      button("▼ Generate") { generate(false) }.enabledIf(liveGeneration.not())
    }

    row {
      // Create a splitter panel to allow resizing the image area
      val scrollPane = ScrollPaneFactory.createScrollPane(drawPanel, true)
      val splitter = com.intellij.ui.OnePixelSplitter(false, 0.6f).apply {
        firstComponent = JPanel().apply {
          layout = java.awt.BorderLayout()
          add(JLabel("Generated image:"), java.awt.BorderLayout.NORTH)
          add(scrollPane, java.awt.BorderLayout.CENTER)
          minimumSize = java.awt.Dimension(200, 150)
        }
        secondComponent = JPanel() // Empty second component for now
        setResizeEnabled(true)
        setHonorComponentsMinimumSize(true)
      }

      cell(splitter)
        .align(AlignX.FILL)
        .align(AlignY.FILL)
    }
      .resizableRow()
  }

  override fun afterBuildUi() {
    generate(liveGeneration.get())
  }

  override fun reset() {
    generate(liveGeneration.get())
  }

  override fun doDispose() {
    super.doDispose()

    // Cancel any pending alarm requests
    if (::generateAlarm.isLateinit && !generateAlarm.isDisposed) {
      try {
        generateAlarm.cancelAllRequests()
      } catch (e: Exception) {
        // Ignore disposal errors
      }
    }

    // Clear the image and dispose draw panel
    if (::drawPanel.isLateinit) {
      try {
        drawPanel.dispose()
      } catch (e: Exception) {
        // Ignore disposal errors
      }
    }

    // Clear error holder
    try {
      contentErrorHolder.clear()
    } catch (e: Exception) {
      // Ignore disposal errors
    }
  }


  // -- Private Methods ----------------------------------------------------- //

  private fun generate(fromConfigChange: Boolean = true) {
    if (configuration.isResetting || (fromConfigChange && !liveGeneration.get())) {
      return
    }

    if (!isDisposed && !generateAlarm.isDisposed) {
      generateAlarm.cancelAllRequests()
      generateAlarm.addRequest({ doGenerate() }, 100)
    }
  }

  private fun doGenerate() {
    if (isDisposed) {
      return
    }

    contentErrorHolder.clear()

    val zplCode = zplEditor.text
    if (zplCode.isBlank()) {
      drawPanel.setImage(null)
      validate()
      return
    }

    val app = com.intellij.openapi.application.ApplicationManager.getApplication()
    app.executeOnPooledThread {
      // Double-check disposal state in background thread
      if (isDisposed) {
        return@executeOnPooledThread
      }

      try {
        val image = ZPLService.getInstance().zplToImage(zplCode)
        SwingUtilities.invokeLater {
          // Triple-check before updating UI
          if (!isDisposed) {
            drawPanel.setImage(image)
            validate()
          }
        }
      } catch (e: Exception) {
        SwingUtilities.invokeLater {
          if (!isDisposed) {
            contentErrorHolder.add(e)
            drawPanel.setImage(null)
            validate()
          }
        }
      }
    }
  }

  // -- Inner Type ---------------------------------------------------------- //

  private class DrawPanel : JPanel() {
    private var image: BufferedImage? = null

    init {
      // Set a reasonable fixed size for the panel
      val size = JBUI.size(400, 300)
      minimumSize = size
      preferredSize = size
      maximumSize = size
    }

    fun setImage(newImage: BufferedImage?) {
      // Dispose old image if it exists to free memory
      image?.flush()
      image = null
      image = newImage

      if (!isDisplayable) {
        return
      }

      revalidateUpwards(this)
      repaint()
      parent?.repaint()
    }

    override fun paintComponent(g: Graphics) {
      super.paintComponent(g)

      // Fill the entire panel with white background
      g.color = Color.WHITE
      g.fillRect(0, 0, width, height)

      val img = image
      if (img == null) {
        // Draw placeholder
        g.color = Color.LIGHT_GRAY
        g.drawRect(0, 0, width - 1, height - 1)

        // Draw placeholder text
        g.color = Color.GRAY
        val fm = g.fontMetrics
        val text = "No image generated"
        val textWidth = fm.stringWidth(text)
        val textHeight = fm.height
        g.drawString(text, (width - textWidth) / 2, (height - textHeight) / 2 + fm.ascent)
        return
      }

      // Calculate scaling to fit image within panel while maintaining aspect ratio
      val panelWidth = width - 10 // Leave some padding
      val panelHeight = height - 10
      val imageWidth = img.width.toDouble()
      val imageHeight = img.height.toDouble()

      if (panelWidth <= 0 || panelHeight <= 0) return

      // Calculate the scale factor to fit the entire image
      val scaleX = panelWidth / imageWidth
      val scaleY = panelHeight / imageHeight
      val scale = minOf(scaleX, scaleY) // Use the smaller scale to ensure the entire image fits

      val scaledWidth = (imageWidth * scale).toInt()
      val scaledHeight = (imageHeight * scale).toInt()

      // Center the scaled image
      val x = (width - scaledWidth) / 2
      val y = (height - scaledHeight) / 2

      // Draw the scaled image
      g.drawImage(img, x, y, scaledWidth, scaledHeight, null)

      // Draw a subtle border around the image
      g.color = Color.LIGHT_GRAY
      g.drawRect(x - 1, y - 1, scaledWidth + 1, scaledHeight + 1)
    }

    private fun revalidateUpwards(parent: Container) {
      parent.revalidate()
      parent.parent?.let { revalidateUpwards(it) }
    }

    fun dispose() {
      image?.flush()
      image = null
    }
  }

  class Factory : DeveloperUiToolFactory<ZPLConverter> {
    override fun getDeveloperUiToolPresentation() =
      DeveloperUiToolPresentation(
        menuTitle = "ZPL Code/Barcode",
        contentTitle = "ZPL Code/Barcode Generator",
      )

    override fun getDeveloperUiToolCreator(
      project: Project?,
      parentDisposable: Disposable,
      context: DeveloperUiToolContext,
    ): (DeveloperToolConfiguration) -> ZPLConverter = { configuration ->
      ZPLConverter(context, configuration, project, parentDisposable)
    }
  }

  // -- Companion Object ---------------------------------------------------- //
}

// -- Service --------------------------------------------------------------- //

@com.intellij.openapi.components.Service
private class ZPLService : Disposable {
  private val client = OkHttpClient()

  fun zplToImage(zplCode: String): BufferedImage {
    val url = "http://api.labelary.com/v1/printers/8dpmm/labels/4x6/0/"
    val mediaType = "application/x-www-form-urlencoded".toMediaType()

    val body = zplCode.toRequestBody(mediaType)
    val request = Request.Builder().url(url).post(body).build()

    client.newCall(request).execute().use { response ->
      if (!response.isSuccessful) {
        throw IllegalStateException("ZPL render request failed: HTTP ${response.code}")
      }
      val imageBytes: ByteArray = Objects.requireNonNull(response.body)!!.bytes()
      return ImageIO.read(ByteArrayInputStream(imageBytes))
        ?: throw IllegalStateException("Failed to decode image from response")
    }
  }

  override fun dispose() {
    // Properly close the OkHttpClient and its resources
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
    client.cache?.close()
  }

  companion object {
    fun getInstance(): ZPLService = com.intellij.openapi.components.service()
  }
}
