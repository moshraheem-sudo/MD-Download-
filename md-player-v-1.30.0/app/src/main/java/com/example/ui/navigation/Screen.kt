package com.example.ui.navigation

sealed class Screen(val route: String) {
    data object Home : Screen("home")
    data object Videos : Screen("videos")
    data object Audios : Screen("audios")
    data object Playlists : Screen("playlists")
    data object History : Screen("history")
    data object Favorites : Screen("favorites")
    data object Settings : Screen("settings")
    data object VideoPlayer : Screen("video_player")
    data object AudioPlayer : Screen("audio_player")

    companion object {
        const val PLAYLIST_DETAIL_ROUTE = "playlist_detail/{playlistId}/{playlistName}"
        fun playlistDetail(playlistId: Long, playlistName: String): String {
            return "playlist_detail/$playlistId/${android.net.Uri.encode(playlistName)}"
        }
    }
}
