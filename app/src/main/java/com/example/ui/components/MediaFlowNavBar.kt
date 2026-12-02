package com.example.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.viewmodel.AppNavScreen

@Composable
fun MediaFlowNavBar(
    currentScreen: AppNavScreen,
    activeDownloadsCount: Int,
    activeTorrentsCount: Int = 0,
    onNavigate: (AppNavScreen) -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationBar(
        modifier = modifier.windowInsetsPadding(WindowInsets.navigationBars),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp
    ) {
        // Home
        NavigationBarItem(
            selected = currentScreen == AppNavScreen.HOME,
            onClick = { onNavigate(AppNavScreen.HOME) },
            icon = {
                Icon(
                    imageVector = if (currentScreen == AppNavScreen.HOME) Icons.Filled.Home else Icons.Outlined.Home,
                    contentDescription = stringResource(R.string.nav_home),
                    modifier = Modifier.size(21.dp)
                )
            },
            label = {
                Text(
                    text = stringResource(R.string.nav_home),
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = (-0.2).sp,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Visible
                )
            },
            modifier = Modifier.testTag("nav_item_home")
        )

        // Browser (SnapTube style)
        NavigationBarItem(
            selected = currentScreen == AppNavScreen.BROWSER,
            onClick = { onNavigate(AppNavScreen.BROWSER) },
            icon = {
                Icon(
                    imageVector = if (currentScreen == AppNavScreen.BROWSER) Icons.Filled.Language else Icons.Outlined.Language,
                    contentDescription = stringResource(R.string.nav_browser),
                    modifier = Modifier.size(21.dp)
                )
            },
            label = {
                Text(
                    text = stringResource(R.string.nav_browser),
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = (-0.2).sp,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Visible
                )
            },
            modifier = Modifier.testTag("nav_item_browser")
        )

        // Torrent
        NavigationBarItem(
            selected = currentScreen == AppNavScreen.TORRENT,
            onClick = { onNavigate(AppNavScreen.TORRENT) },
            icon = {
                if (activeTorrentsCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ) {
                                Text(activeTorrentsCount.toString(), fontSize = 9.sp)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (currentScreen == AppNavScreen.TORRENT) Icons.Filled.FolderZip else Icons.Outlined.FolderZip,
                            contentDescription = stringResource(R.string.nav_torrent),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                } else {
                    Icon(
                        imageVector = if (currentScreen == AppNavScreen.TORRENT) Icons.Filled.FolderZip else Icons.Outlined.FolderZip,
                        contentDescription = stringResource(R.string.nav_torrent),
                        modifier = Modifier.size(21.dp)
                    )
                }
            },
            label = {
                Text(
                    text = stringResource(R.string.nav_torrent),
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = (-0.2).sp,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Visible
                )
            },
            modifier = Modifier.testTag("nav_item_torrent")
        )

        // Downloads
        NavigationBarItem(
            selected = currentScreen == AppNavScreen.DOWNLOADS,
            onClick = { onNavigate(AppNavScreen.DOWNLOADS) },
            icon = {
                if (activeDownloadsCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary
                            ) {
                                Text(activeDownloadsCount.toString(), fontSize = 9.sp)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (currentScreen == AppNavScreen.DOWNLOADS) Icons.Filled.Download else Icons.Outlined.Download,
                            contentDescription = stringResource(R.string.nav_downloads),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                } else {
                    Icon(
                        imageVector = if (currentScreen == AppNavScreen.DOWNLOADS) Icons.Filled.Download else Icons.Outlined.Download,
                        contentDescription = stringResource(R.string.nav_downloads),
                        modifier = Modifier.size(21.dp)
                    )
                }
            },
            label = {
                Text(
                    text = stringResource(R.string.nav_downloads),
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = (-0.2).sp,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Visible
                )
            },
            modifier = Modifier.testTag("nav_item_downloads")
        )

        // Settings
        NavigationBarItem(
            selected = currentScreen == AppNavScreen.SETTINGS,
            onClick = { onNavigate(AppNavScreen.SETTINGS) },
            icon = {
                Icon(
                    imageVector = if (currentScreen == AppNavScreen.SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.nav_settings),
                    modifier = Modifier.size(21.dp)
                )
            },
            label = {
                Text(
                    text = stringResource(R.string.nav_settings),
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    letterSpacing = (-0.2).sp,
                    softWrap = false,
                    maxLines = 1,
                    overflow = TextOverflow.Visible
                )
            },
            modifier = Modifier.testTag("nav_item_settings")
        )
    }
}
