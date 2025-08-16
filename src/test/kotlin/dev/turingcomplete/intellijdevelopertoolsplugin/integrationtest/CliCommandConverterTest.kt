package dev.turingcomplete.intellijdevelopertoolsplugin.integrationtest

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.junit5.TestApplication
import dev.turingcomplete.intellijdevelopertoolsplugin.settings.DeveloperToolConfiguration
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.base.DeveloperUiToolContext
import dev.turingcomplete.intellijdevelopertoolsplugin.tool.ui.converter.CliCommandConverter
import java.util.*
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@TestApplication
class CliCommandConverterTest {
  // -- Properties ---------------------------------------------------------- //

  private lateinit var disposable: Disposable

  // -- Initialization ------------------------------------------------------ //
  @BeforeEach
  fun setUp() {
    disposable = Disposer.newDisposable("CliCommandConverterTest")
  }

  @AfterEach
  fun tearDown() {
    Disposer.dispose(disposable)
  }

  // -- Exported Methods ---------------------------------------------------- //

  @Test
  fun `test toTarget()`() {
    val cliCommandConverter =
      CliCommandConverter(
        DeveloperToolConfiguration("Test", UUID.randomUUID(), emptyMap()),
        disposable,
        context,
        null,
      )
    val actual =
      String(
        cliCommandConverter.doConvertToTarget(
          "  app -foo   --baz ---baz     -foo-bar \"foo -baz\"   '-foo-bar'".toByteArray()
        )
      )

    // Normalize line separators for cross-platform compatibility
    val normalizedActual = actual.replace("\r\n", "\n").replace("\r", "\n")
    val expected = "app \\\n  -foo \\\n  --baz \\\n  ---baz \\\n  -foo-bar \"foo -baz\" '-foo-bar'"
    val normalizedExpected = expected.replace("\r\n", "\n").replace("\r", "\n")

    assertThat(normalizedActual).isEqualTo(normalizedExpected)
  }

  @Test
  fun `test toSource()`() {
    val cliCommandConverter =
      CliCommandConverter(
        DeveloperToolConfiguration("Test", UUID.randomUUID(), emptyMap()),
        disposable,
        context,
        null,
      )
    val input = "app \\\n  -foo \\\n  --baz \\\n  ---baz \\\n  -foo-bar \"foo -baz\" '-foo-bar'"
    val normalizedInput = input.replace("\r\n", "\n").replace("\r", "\n")
    val actual = cliCommandConverter.doConvertToSource(normalizedInput.toByteArray())
    assertThat(String(actual)).isEqualTo("app -foo --baz ---baz -foo-bar \"foo -baz\" '-foo-bar'")
  }

  // -- Private Methods ----------------------------------------------------- //
  // -- Inner Type ---------------------------------------------------------- //
  // -- Companion Object ---------------------------------------------------- //

  companion object {
    private val context = DeveloperUiToolContext("cli-command-converter", true)
  }
}
