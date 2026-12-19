// hub-player's window: mpv draws the film into it first (VideoLayer), The Hub's page over it (transparent where the page is).
import QtQuick
import QtQuick.Window
import QtWebEngine
import QtWebChannel

Window {
    id: win
    title: "The Hub"
    color: "black"
    width: 1280; height: 720
    visibility: fullscreen ? Window.FullScreen : Window.Windowed
    visible: true

    WebChannel { id: channel; objectName: "channel" }

    WebEngineProfile {
        id: profile
        storageName: "hub-player"
        offTheRecord: false
        persistentCookiesPolicy: WebEngineProfile.ForcePersistentCookies
        httpCacheType: WebEngineProfile.DiskHttpCache
    }

    WebEngineView {
        id: web
        objectName: "web"
        anchors.fill: parent
        focus: true
        profile: profile
        backgroundColor: "transparent"
        webChannel: channel
        url: startUrl

        settings.playbackRequiresUserGesture: false
        settings.fullScreenSupportEnabled: true
        settings.showScrollBars: false
        settings.focusOnNavigationEnabled: true

        readonly property var hubOrigin: new RegExp(hubOrigins)

        Component.onCompleted: {
            const lib = WebEngine.script()
            lib.name = "qwebchannel"
            lib.sourceUrl = "qrc:///qtwebchannel/qwebchannel.js"
            lib.injectionPoint = WebEngineScript.DocumentCreation
            lib.worldId = WebEngineScript.MainWorld
            lib.runsOnSubFrames = false
            const boot = WebEngine.script()
            boot.name = "wcNative"
            boot.sourceCode = bridgeJs
            boot.injectionPoint = WebEngineScript.DocumentCreation
            boot.worldId = WebEngineScript.MainWorld
            boot.runsOnSubFrames = false
            web.userScripts.insert([lib, boot])
            // Setting the profile replaces the page, which comes back with Chromium's white background.
            web.backgroundColor = "transparent"
            web.forceActiveFocus()
        }

        // Voice search needs the microphone; only The Hub gets it, nothing else is granted.
        onPermissionRequested: function(permission) {
            const o = permission.origin.toString().replace(/\/$/, "")
            if (permission.permissionType === WebEnginePermission.PermissionType.MediaAudioCapture && hubOrigin.test(o))
                permission.grant()
            else
                permission.deny()
        }
        onJavaScriptConsoleMessage: function(level, message, line, source) {
            if (level > 0 || message.startsWith("TEST")) console.log("page: " + message + " (" + source + ":" + line + ")")
        }
        onFullScreenRequested: function(request) { request.accept() }
        onNewWindowRequested: function(request) { console.log("hub-player: ignored new window " + request.requestedUrl) }
        onContextMenuRequested: function(request) { request.accepted = true }
        onLoadingChanged: function(info) { if (info.status === WebEngineView.LoadSucceededStatus) web.forceActiveFocus() }
        onRenderProcessTerminated: function(status, code) {
            console.log("hub-player: page process ended (" + status + ", " + code + "), reloading")
            player.stop()
            reloadTimer.start()
        }
        Timer { id: reloadTimer; interval: 1000; onTriggered: web.reload() }
    }
}
