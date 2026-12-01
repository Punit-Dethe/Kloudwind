package dev.cloudwind.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cloudwind.app.FolderRow
import dev.cloudwind.app.HomeActions
import dev.cloudwind.app.UiState

private enum class FolderKindTab { MEDIA, FILES }

/**
 * Tab 2: Folders — Media (Photo Library) and Files (Documents, Downloads, Audio, custom folders).
 */
@Composable
fun FoldersTab(
    ui: UiState,
    a: HomeActions,
    onSelectFolder: (FolderRow) -> Unit,
) {
    val col = CwTheme.colors
    var section by remember { mutableStateOf(FolderKindTab.MEDIA) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Folders",
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.0).sp,
                color = col.ink1,
            )
            TintedBluePill(
                text = "+ Add Folder",
                onClick = if (section == FolderKindTab.FILES) a.pickFileFolder else a.pickFolder,
            )
        }

        SlidingSegmentedControl(
            options = listOf(
                FolderKindTab.MEDIA to "Media",
                FolderKindTab.FILES to "Files",
            ),
            selected = section,
            onSelect = { section = it },
        )

        AnimatedContent(
            targetState = section,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "folderKindSwitch",
        ) { tab ->
            when (tab) {
                FolderKindTab.MEDIA -> {
                    val allFolders = ui.folders + ui.availableFolders
                    FolderListSection(
                        folders = allFolders,
                        ui = ui,
                        emptyTitle = "No Media Folders",
                        emptyHint = "Tap + Add Folder above to choose a folder.",
                        footerHint = null,
                        onSelectFolder = onSelectFolder,
                    )
                }

                FolderKindTab.FILES -> {
                    val allFileFolders = ui.fileFolders + ui.availableFileFolders
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (!ui.allFilesAccess) {
                            InsetCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "All Files Access",
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = col.ink1,
                                        )
                                        Text(
                                            text = "Discover Documents, Downloads, and Audio.",
                                            fontSize = 13.sp,
                                            color = col.ink2,
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    TintedBluePill("Allow", onClick = a.allowAllFiles)
                                }
                            }
                        }

                        FolderListSection(
                            folders = allFileFolders,
                            ui = ui,
                            emptyTitle = "No File Folders",
                            emptyHint = if (ui.allFilesAccess) {
                                "Tap + Add Folder to back up any folder."
                            } else {
                                "Allow access above, or tap + Add Folder."
                            },
                            footerHint = "Saved to PC Files Backup, separate from photos.",
                            onSelectFolder = onSelectFolder,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderListSection(
    folders: List<FolderRow>,
    ui: UiState,
    emptyTitle: String,
    emptyHint: String,
    footerHint: String?,
    onSelectFolder: (FolderRow) -> Unit,
) {
    val col = CwTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InsetCard {
            if (folders.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(emptyTitle, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = col.ink1)
                    Text(emptyHint, fontSize = 13.5.sp, color = col.ink2)
                }
            } else {
                folders.forEachIndexed { idx, folder ->
                    if (idx > 0) Hairline(indent = 72.dp)
                    FolderListRow(
                        folder = folder,
                        thumbDirPath = ui.thumbDirPath,
                        thumbFile = if (folder.isFiles) null else ui.folderThumbs[folder.path],
                        onClick = { onSelectFolder(folder) },
                    )
                }
            }
        }

        if (footerHint != null) {
            Text(
                text = footerHint,
                fontSize = 13.sp,
                color = col.ink2,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Folders marked", fontSize = 13.sp, color = col.ink2)
                HouseSmallIcon(col.ink2, Modifier.size(13.dp))
                Text("stay on your home Wi-Fi.", fontSize = 13.sp, color = col.ink2)
            }
        }
    }
}

@Composable
private fun FolderListRow(
    folder: FolderRow,
    thumbDirPath: String,
    thumbFile: String?,
    onClick: () -> Unit,
) {
    val col = CwTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (folder.isFiles) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (folder.selected) col.blueTint else col.fillSecondary),
                    contentAlignment = Alignment.Center,
                ) {
                    FileDocTileIcon(
                        tint = if (folder.selected) col.blue else col.ink2,
                        modifier = Modifier.size(21.dp),
                    )
                }
            } else {
                CachedThumbImage(
                    thumbDirPath = thumbDirPath,
                    thumbFile = thumbFile,
                    fallbackArt = thumbArtForFolder(folder.path),
                    modifier = Modifier.size(44.dp),
                    cornerRadius = 8.dp,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = folder.displayName,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Normal,
                    color = if (folder.selected) col.ink1 else col.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (folder.selected && !folder.pcFolder.equals(folder.displayName, ignoreCase = true)) {
                    Text(
                        text = "PC / ${folder.pcFolder}",
                        fontSize = 12.5.sp,
                        color = col.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (folder.selected && folder.homeOnly) {
                HouseSmallIcon(col.ink2, Modifier.size(13.dp))
            }
            Text(
                text = if (folder.selected) "%,d".format(folder.count) else "Off",
                fontSize = 16.5.sp,
                color = col.ink2,
            )
            ChevronIcon(col.ink3)
        }
    }
}
