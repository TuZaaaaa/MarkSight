package marksight

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.ui.jcef.JBCefBrowser
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.network.CefRequest
import java.awt.Dimension
import javax.swing.Action
import javax.swing.JComponent

internal class MarkdownDiffViewer(project: Project, filename: String, html: String) : DialogWrapper(project) {
    private val browser = JBCefBrowser()

    init {
        Disposer.register(disposable, browser)
        browser.jbCefClient.addRequestHandler(object : CefRequestHandlerAdapter() {
            override fun onBeforeBrowse(
                browser: CefBrowser,
                frame: CefFrame,
                request: CefRequest,
                userGesture: Boolean,
                isRedirect: Boolean,
            ): Boolean {
                if (userGesture && !isRedirect) {
                    MarkdownRenderer.safeWebUrl(request.url)?.let(BrowserUtil::browse)
                }
                return userGesture || isRedirect
            }
        }, browser.cefBrowser)
        browser.jbCefClient.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
            override fun onBeforePopup(browser: CefBrowser, frame: CefFrame, url: String, target: String): Boolean {
                MarkdownRenderer.safeWebUrl(url)?.let(BrowserUtil::browse)
                return true
            }
        }, browser.cefBrowser)
        title = "Markdown Visual Diff — $filename"
        isModal = false
        setOKButtonText("Close")
        init()
        browser.loadHTML(html)
    }

    override fun createCenterPanel(): JComponent =
        browser.component.apply { preferredSize = Dimension(1000, 640) }

    override fun createActions(): Array<Action> = arrayOf(okAction)
}
