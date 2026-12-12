package org.watchcraft.android.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.watchcraft.android.Navigation
import org.watchcraft.android.ui.theme.HubDeviceClass
import org.watchcraft.android.ui.theme.HubTheme

/**
 * The sheets, on both device classes, drawn as panels.
 *
 * A `Dialog` cannot be composed in a `@Preview`, so these show `MenuPanel` — the part with the look: the panel
 * colour and 28 dp radius, the 24 sp title with its corner button, the amber group headings, a selected row with
 * its tick and a plain row with its chevron. What a preview cannot show is the window itself: the 0.55 scrim, the
 * bottom anchoring, and Back closing the sheet. Those are pinned where they are strings — the titles, the
 * subtitles, "Done"/"Back", every row — by `MenuModelTest`, and the rest is on the manual TV checklist.
 *
 * The content comes from the same functions the running sheets use, so a changed row shows up here instead of
 * drifting.
 */
@Preview(name = "Your Hub — TV", group = "Hub menu", device = TV_SPEC)
@Composable
private fun YourHubTvPreview() {
    PreviewFrame {
        MenuPanel(
            title = MenuText.YOUR_HUB,
            cornerLabel = MenuText.DONE,
            onCorner = {},
            tall = true,
        ) {
            for (section in yourHubSections("/settings")) {
                MenuHeading(section.heading)
                for (entry in section.features) {
                    MenuRowView(row = entry.row, onClick = {})
                    MenuRowGap()
                }
            }
            Spacer(Modifier.height(24.dp))
            MenuAction(label = MenuText.CUSTOMIZE_BOTTOM_BAR, onClick = {})
            Spacer(Modifier.height(12.dp))
            MenuAction(label = landingButtonLabel("/"), onClick = {})
        }
    }
}

@Preview(name = "Server and app — TV", group = "Hub menu", device = TV_SPEC)
@Composable
private fun ServerAndAppTvPreview() {
    PreviewFrame {
        MenuPanel(
            title = MenuText.SERVER_AND_APP,
            cornerLabel = MenuText.DONE,
            onCorner = {},
            tall = false,
        ) {
            Spacer(Modifier.height(4.dp))
            for (entry in serverOptionEntries("https://hub.tdgs.org", "0.2.0", nativeScreens = true)) {
                MenuRowView(row = entry.row, onClick = {})
                MenuRowGap()
            }
        }
    }
}

@Preview(name = "Page options — phone", group = "Hub menu", device = PHONE_SPEC)
@Composable
private fun PageOptionsPhonePreview() {
    PreviewFrame(deviceClass = HubDeviceClass.PHONE) {
        MenuPanel(
            title = pageTitle("/settings?tab=categories"),
            cornerLabel = MenuText.DONE,
            onCorner = {},
            tall = false,
        ) {
            Spacer(Modifier.height(4.dp))
            for (entry in pageOptionEntries()) {
                MenuRowView(row = entry.row, onClick = {})
                MenuRowGap()
            }
        }
    }
}

@Preview(name = "Bottom bar — phone", group = "Hub menu", device = PHONE_SPEC)
@Composable
private fun BottomBarPhonePreview() {
    PreviewFrame(deviceClass = HubDeviceClass.PHONE) {
        MenuPanel(
            title = MenuText.BOTTOM_BAR,
            subtitle = MenuText.BOTTOM_BAR_SUBTITLE,
            cornerLabel = MenuText.DONE,
            onCorner = {},
            tall = false,
        ) {
            Spacer(Modifier.height(8.dp))
            for (entry in slotEntries(Navigation.DEFAULTS.toList())) {
                MenuRowView(row = entry.row, onClick = {})
                MenuRowGap()
            }
            Spacer(Modifier.height(16.dp))
            MenuAction(label = MenuText.RESET_DEFAULTS, onClick = {})
        }
    }
}

@Preview(name = "Button picker — TV", group = "Hub menu", device = TV_SPEC)
@Composable
private fun ShortcutTvPreview() {
    PreviewFrame {
        MenuPanel(
            title = buttonLabel(1),
            subtitle = MenuText.SHORTCUT_SUBTITLE,
            cornerLabel = MenuText.BACK,
            onCorner = {},
            tall = true,
        ) {
            for (section in featureSections(Navigation.choices(), "/today")) {
                MenuHeading(section.heading)
                for (entry in section.features) {
                    MenuRowView(row = entry.row, onClick = {})
                    MenuRowGap()
                }
            }
        }
    }
}

/**
 * The screen a sheet sits on: the app background, the panel alone at the bottom, as the dialog anchors it.
 *
 * The theme is applied here rather than by each preview, because `MenuPanel` reads `HubTheme` and a sheet is
 * always drawn inside the shell's own theme.
 */
@Composable
private fun PreviewFrame(
    deviceClass: HubDeviceClass = HubDeviceClass.TV,
    content: @Composable () -> Unit,
) {
    HubTheme(deviceClass) {
        Box(
            modifier = Modifier.fillMaxSize().background(HubTheme.colors.background).padding(16.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            content()
        }
    }
}

private const val TV_SPEC = "spec:width=960dp,height=540dp,dpi=320"
private const val PHONE_SPEC = "spec:width=411dp,height=891dp,dpi=420"
