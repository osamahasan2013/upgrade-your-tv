@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package tv.cleanyour.feature.manage

import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.cleanyour.core.flows.FilesIntent
import tv.cleanyour.core.flows.FilesNote
import tv.cleanyour.core.flows.FilesState
import tv.cleanyour.core.probe.StorageBreakdown
import tv.cleanyour.core.probe.StorageVolume
import tv.cleanyour.core.probe.TvPath
import tv.cleanyour.ui.design.component.Banner
import tv.cleanyour.ui.design.component.BannerTone
import tv.cleanyour.ui.design.component.ConfirmQuestion
import tv.cleanyour.ui.design.component.CytBottomSheet
import tv.cleanyour.ui.design.component.CytIconButton
import tv.cleanyour.ui.design.component.CytTopBar
import tv.cleanyour.ui.design.component.Gap
import tv.cleanyour.ui.design.component.ListDivider
import tv.cleanyour.ui.design.component.ListGroup
import tv.cleanyour.ui.design.component.ListRow
import tv.cleanyour.ui.design.component.ProgressBar
import tv.cleanyour.ui.design.component.ScreenScaffold
import tv.cleanyour.ui.design.component.ScreenTitle
import tv.cleanyour.ui.design.component.SecondaryButton
import tv.cleanyour.ui.design.component.Spinner
import tv.cleanyour.ui.design.icon.CytIcons
import tv.cleanyour.ui.design.theme.CytTheme
import tv.cleanyour.ui.design.theme.Glow

// Files on the TV (FilesMachine): what uses the space, then the folders and files to look through and delete.
@Composable
fun FilesScreen(state: FilesState, onIntent: (FilesIntent) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    fun bytes(n: Long): String = Formatter.formatShortFileSize(context, n)
    val atRoot = state.path.names.isEmpty()
    ScreenScaffold(Glow.Tv, modifier, topBar = {
        CytTopBar(onBack = { if (atRoot) onBack() else onIntent(FilesIntent.Up) }, trailing = {
            if (state.listing || state.loading) Box(Modifier.padding(horizontal = 16.dp)) { Spinner() }
            else CytIconButton(CytIcons.Refresh, stringResource(R.string.storage_refresh_cd), { onIntent(FilesIntent.Refresh) })
        })
    }) {
        ScreenTitle(stringResource(R.string.files_title), Modifier.padding(top = 20.dp))
        if (state.noTv) {
            Banner(stringResource(R.string.video_note_no_tv), BannerTone.WARNING, Modifier.padding(top = 16.dp))
            return@ScreenScaffold
        }
        state.note?.let { n ->
            val (text, tone) = when (n) {
                is FilesNote.Deleted -> msg(R.string.files_note_deleted, "name" to n.name, "size" to (n.bytes?.let { bytes(it) } ?: "?")) to BannerTone.SUCCESS
                is FilesNote.DeleteFailed -> msg(R.string.files_note_delete_failed, "name" to n.name) to BannerTone.DANGER
                FilesNote.NoTv -> stringResource(R.string.video_note_no_tv) to BannerTone.WARNING
            }
            Banner(text, tone, Modifier.padding(top = 16.dp), actionLabel = stringResource(R.string.storage_note_ok), onAction = { onIntent(FilesIntent.DismissNote) })
        }
        if (atRoot && state.path.root == TvPath.SHARED) {
            state.breakdown?.let { Breakdown(it, state.volumes.firstOrNull { v -> v.kind == StorageVolume.Kind.INTERNAL }, ::bytes) }
                ?: if (state.loading) LiveLine(stringResource(R.string.files_measuring_tv)) else Unit
            // USB drives, as their own roots.
            val usb = state.volumes.filter { it.kind == StorageVolume.Kind.EXTERNAL }
            if (usb.isNotEmpty()) {
                SectionLabel(stringResource(R.string.files_drives))
                ListGroup {
                    usb.forEachIndexed { i, v ->
                        if (i > 0) ListDivider()
                        ListRow(msg(R.string.storage_external, "id" to v.id), subtitle = msg(R.string.storage_free_of, "free" to bytes(v.freeKb * 1024), "total" to bytes(v.totalKb * 1024)),
                            onClick = { onIntent(FilesIntent.Root(v.mount)) })
                    }
                }
            }
        }
        SectionLabel(if (atRoot) stringResource(if (state.path.root == TvPath.SHARED) R.string.files_shared else R.string.files_drive_files)
            else state.path.absolute.removePrefix(TvPath.SHARED).ifEmpty { "/" })
        if (!atRoot) SecondaryButton(stringResource(R.string.files_up), { onIntent(FilesIntent.Up) }, Modifier.padding(bottom = 12.dp))
        if (state.measuring) LiveLine(stringResource(R.string.files_measuring))
        val shown = state.shown
        if (!state.listing && shown.isEmpty()) Body(stringResource(R.string.files_empty))
        else ListGroup {
            shown.forEachIndexed { i, e ->
                if (i > 0) ListDivider()
                val size = state.sizeOf(e)
                val sub = listOfNotNull(
                    if (e.folder) stringResource(R.string.files_folder) else null,
                    size?.let { bytes(it) },
                    shortDateTime(e.modifiedSeconds * 1000, locale),
                ).joinToString(" · ")
                val kept = state.path.child(e.name).kept
                ListRow(e.name, subtitle = sub, onClick = if (e.folder) ({ onIntent(FilesIntent.Open(e.name)) }) else null,
                    trailing = if (kept) null else ({
                        if (state.deleting == e.name) Box(Modifier.padding(horizontal = 16.dp)) { Spinner() }
                        else CytIconButton(CytIcons.Delete, msg(R.string.storage_delete_cd, "name" to e.name), { onIntent(FilesIntent.AskDelete(e.name)) },
                            tint = CytTheme.colors.danger)
                    }), chevron = e.folder && kept)
            }
        }
        Body(stringResource(R.string.files_private_note), Modifier.padding(top = 16.dp))
        Gap(24.dp)
    }
    state.askDelete?.let { e ->
        CytBottomSheet({ onIntent(FilesIntent.CancelDelete) }) {
            val size = state.sizeOf(e)?.let { bytes(it) } ?: "?"
            ConfirmQuestion(
                msg(R.string.storage_delete_title, "name" to e.name),
                msg(if (e.folder) R.string.files_delete_folder_body else R.string.storage_delete_body, "size" to size),
                stringResource(R.string.storage_delete_button), { onIntent(FilesIntent.ConfirmDelete) },
                stringResource(R.string.storage_delete_cancel), { onIntent(FilesIntent.CancelDelete) },
            )
        }
    }
}

@Composable
private fun ColumnScope.Breakdown(b: StorageBreakdown, internal: StorageVolume?, bytes: (Long) -> String) {
    SectionLabel(stringResource(R.string.files_what_uses))
    val total = internal?.totalKb?.times(1024)?.takeIf { it > 0 }
    val kinds = listOf(
        R.string.files_kind_system to b.system, R.string.files_kind_apps to b.apps, R.string.files_kind_app_data to b.appData,
        R.string.files_kind_cache to b.appCache, R.string.files_kind_videos to b.videos, R.string.files_kind_photos to b.photos,
        R.string.files_kind_audio to b.audio, R.string.files_kind_downloads to b.downloads, R.string.files_kind_other to b.other,
    ).filter { (it.second ?: 0) > 0 }.sortedByDescending { it.second }
    ListGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            internal?.let {
                Text(msg(R.string.storage_free_of, "free" to bytes(it.freeKb * 1024), "total" to bytes(it.totalKb * 1024)),
                    color = CytTheme.colors.textPrimary, style = CytTheme.type.bodyLarge)
            }
            kinds.forEach { (label, v) ->
                val n = v ?: 0
                Text("${stringResource(label)} · ${bytes(n)}", Modifier.padding(top = 12.dp), color = CytTheme.colors.textSecondary, style = CytTheme.type.bodyMedium)
                if (total != null) ProgressBar((n.toFloat() / total).coerceIn(0f, 1f), Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Text(stringResource(R.string.files_measure_note), Modifier.padding(top = 12.dp), color = CytTheme.colors.textTertiary, style = CytTheme.type.bodySmall)
        }
    }
    val top = b.perApp.take(12)
    if (top.isNotEmpty()) {
        SectionLabel(stringResource(R.string.files_biggest_apps))
        ListGroup {
            top.forEachIndexed { i, a ->
                if (i > 0) ListDivider()
                ListRow(a.pkg, subtitle = msg(R.string.files_app_line, "total" to bytes(a.total), "app" to bytes(a.app), "data" to bytes(a.data), "cache" to bytes(a.cache)))
            }
        }
    }
}
