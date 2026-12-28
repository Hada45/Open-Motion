package app.absentmotion.desk

import java.awt.Taskbar

object DeskNotify {
    internal fun macCommand(title: String, text: String): List<String> =
        listOf("osascript", "-e", "on run argv", "-e", "display notification (item 1 of argv) with title (item 2 of argv)", "-e", "end run", text, title)

    internal fun linuxCommand(title: String, text: String): List<String> = listOf("notify-send", "--app-name=Open Motion Native", title, text)

    fun show(title: String, text: String) {
        Thread {
            runCatching {
                when {
                    DeskOs.mac -> ProcessBuilder(macCommand(title, text)).redirectErrorStream(true).start().waitFor()
                    DeskOs.windows -> tray(title, text)
                    else -> if (runCatching { ProcessBuilder(linuxCommand(title, text)).start().waitFor() == 0 }.getOrDefault(false).not()) tray(title, text)
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun tray(title: String, text: String) {
        if (!java.awt.SystemTray.isSupported()) return
        val tray = java.awt.SystemTray.getSystemTray()
        val size = tray.trayIconSize.width.coerceAtLeast(16)
        val image = DeskWindow.icons.filter { it.getWidth(null) >= size }.minByOrNull { it.getWidth(null) } ?: DeskWindow.icons.lastOrNull() ?: return
        val icon = java.awt.TrayIcon(image, "Open Motion Native").apply { isImageAutoSize = true }
        tray.add(icon)
        icon.displayMessage(title, text, java.awt.TrayIcon.MessageType.INFO)
        Thread.sleep(8000)
        tray.remove(icon)
    }
}

object DeskTaskbar {
    private val taskbar: Taskbar? = runCatching { Taskbar.getTaskbar().takeIf { Taskbar.isTaskbarSupported() } }.getOrNull()

    fun progress(percent: Int?) {
        val bar = taskbar ?: return
        runCatching {
            if (bar.isSupported(Taskbar.Feature.PROGRESS_VALUE)) bar.setProgressValue(percent ?: -1)
            if (bar.isSupported(Taskbar.Feature.ICON_BADGE_TEXT)) bar.setIconBadge(percent?.let { "$it%" })
            val window = DeskFiles.window
            if (window != null && bar.isSupported(Taskbar.Feature.PROGRESS_STATE_WINDOW)) {
                bar.setWindowProgressState(window, if (percent == null) Taskbar.State.OFF else Taskbar.State.NORMAL)
                if (percent != null && bar.isSupported(Taskbar.Feature.PROGRESS_VALUE_WINDOW)) bar.setWindowProgressValue(window, percent)
            }
        }
    }

    fun attention() {
        val bar = taskbar ?: return
        runCatching { if (bar.isSupported(Taskbar.Feature.USER_ATTENTION)) bar.requestUserAttention(true, false) }
    }
}
