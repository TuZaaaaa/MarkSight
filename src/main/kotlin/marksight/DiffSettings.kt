package marksight

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent

internal data class DiffSettings(
    val unified: Boolean = false,
    val hideUnchanged: Boolean = false,
    val wordWrap: Boolean = true,
    val syncScroll: Boolean = true,
) {
    fun save() = with(PropertiesComponent.getInstance()) {
        setValue("marksight.unified", unified, false)
        setValue("marksight.hideUnchanged", hideUnchanged, false)
        setValue("marksight.wordWrap", wordWrap, true)
        setValue("marksight.syncScroll", syncScroll, true)
    }

    companion object {
        fun load(): DiffSettings = with(PropertiesComponent.getInstance()) {
            DiffSettings(
                unified = getBoolean("marksight.unified", false),
                hideUnchanged = getBoolean("marksight.hideUnchanged", false),
                wordWrap = getBoolean("marksight.wordWrap", true),
                syncScroll = getBoolean("marksight.syncScroll", true),
            )
        }
    }
}

internal class DiffSettingsConfigurable : Configurable {
    private val view = ComboBox(arrayOf("Side-by-side", "Unified"))
    private val hide = JBCheckBox("Hide unchanged")
    private val wrap = JBCheckBox("Word wrap")
    private val sync = JBCheckBox("Sync scroll in side-by-side view")

    override fun getDisplayName(): String = "MarkSight"

    override fun createComponent(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Default view", view)
        .addComponent(hide)
        .addComponent(wrap)
        .addComponent(sync)
        .panel

    override fun isModified(): Boolean = settings() != DiffSettings.load()

    override fun apply() = settings().save()

    override fun reset() {
        val settings = DiffSettings.load()
        view.selectedIndex = if (settings.unified) 1 else 0
        hide.isSelected = settings.hideUnchanged
        wrap.isSelected = settings.wordWrap
        sync.isSelected = settings.syncScroll
    }

    private fun settings() = DiffSettings(view.selectedIndex == 1, hide.isSelected, wrap.isSelected, sync.isSelected)
}
