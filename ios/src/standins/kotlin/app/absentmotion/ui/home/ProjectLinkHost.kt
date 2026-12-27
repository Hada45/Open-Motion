package app.absentmotion.ui.home

import app.absentmotion.ios.IosAppState
import app.absentmotion.ios.screenScope
import app.absentmotion.library.projectFileHttp
import app.absentmotion.library.projectFileLink
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ProjectLinkHost(private val app: IosAppState, value: String) {
    private val scope = screenScope()
    val flow = ProjectLinkFlow(app.context, scope, value, ::projectFileHttp, ::projectFileLink) { uri, alightShare ->
        app.importFiles(listOf(uri), asProjects = alightShare, fromLink = true).firstOrNull()?.id
    }

    fun begin() = flow.begin()

    fun stop() {
        flow.dispose()
        scope.cancel()
    }

    fun open() {
        val id = flow.importedId ?: return
        if (flow.importedIsTemplate) app.openTemplate(id) else app.scope?.launch { app.open(id) }
    }

    val qrCount get() = flow.qrLinks.size
    val chosenCount get() = flow.chosen.size
    val failureCount get() = flow.failures.size

    fun qrTitle(index: Int) = flow.qrLinks[index].let { flow.qrPreviews[it]?.first?.title ?: projectQrLabel(it) }
    fun qrPicture(index: Int) = flow.qrPreviews[flow.qrLinks[index]]?.second
    fun qrTicked(index: Int) = flow.qrLinks[index] in flow.ticked
    fun tick(index: Int, checked: Boolean) = flow.tick(flow.qrLinks[index], checked)
    fun failureLink(index: Int) = flow.failures[index].first.toString()
    fun failureReason(index: Int) = flow.failures[index].second
    fun typed(text: String) = flow.edit(text)
    val linked get() = flow.link != null
    val previewTitle get() = flow.preview?.title
    val previewDetail get() = flow.preview?.description
}
