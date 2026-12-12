package com.rld.justlisten.di

import com.rld.justlisten.viewmodel.addplaylist.AddPlaylistViewModel
import com.rld.justlisten.viewmodel.library.LibraryViewModel
import com.rld.justlisten.viewmodel.playlist.PlaylistViewModel
import com.rld.justlisten.viewmodel.playlistdetail.PlaylistDetailViewModel
import com.rld.justlisten.viewmodel.search.SearchViewModel
import com.rld.justlisten.viewmodel.settings.SettingsViewModel
import com.rld.justlisten.viewmodel.player.PlayerViewModel
import com.rld.justlisten.viewmodel.comments.CommentsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import com.rld.justlisten.viewmodel.seeall.SeeAllViewModel
import com.rld.justlisten.viewmodel.artistprofile.ArtistProfileViewModel
import com.rld.justlisten.viewmodel.feed.FeedViewModel
import com.rld.justlisten.datalayer.repositories.FeedRepository
import com.rld.justlisten.datalayer.repositories.FeedRepositoryImpl
import org.koin.dsl.module
import org.koin.core.module.dsl.viewModel

import com.rld.justlisten.viewmodel.artistdashboard.ArtistDashboardViewModel
import com.rld.justlisten.media.PlayHistoryTracker
import com.rld.justlisten.datalayer.repositories.*

fun appModule() = module {
    // Single instances
    single<FavoritesRepository> { FavoritesRepositoryImpl(get(), get(), get()) }
    single<LibraryRepository> { LibraryRepositoryImpl(get(), get(), get()) }
    single<PlaylistRepository> { PlaylistRepositoryImpl(get(), get()) }
    single<SearchRepository> { SearchRepositoryImpl(get(), get()) }
    single<SettingsRepository> { SettingsRepositoryImpl(get()) }
    single<AuthRepository> { AuthRepositoryImpl(apiClient = get(), secureStorage = get(), pkceCrypto = get(), syncRepository = get(), localDb = get()) }
    single<SyncRepository> {
        SyncRepositoryImpl(
            localDb = get(),
            apiClient = get(),
            secureStorage = get(),
            retryScheduler = get(),
        )
    }
    single<FeedRepository> { FeedRepositoryImpl(get(), get(), get()) }
    single<CommentsRepository> { CommentsRepositoryImpl(get()) }
    single<NotificationRepository> { NotificationRepositoryImpl(get()) }
    single<ArtistDashboardRepository> { ArtistDashboardRepositoryImpl(get()) }
    single<ArtistProfileRepository> { ArtistProfileRepositoryImpl(get(), get()) }
    single<LyricsRepository> { LyricsRepositoryImpl() }
    single<SmartPlaylistRepository> { SmartPlaylistRepositoryImpl(get()) }
    single { PlayHistoryTracker(get(), get()) }
    
    // ViewModels
    viewModel { LibraryViewModel(get(), get(), get(), get()) }
    viewModel { PlaylistViewModel(get(), get(), get()) }
    viewModel { SearchViewModel(get(), get()) }
    viewModel { PlaylistDetailViewModel(get(), get(), get(), get()) }
    viewModel { AddPlaylistViewModel(get()) }
    viewModel { SeeAllViewModel(get(), get()) }
    viewModel { ArtistProfileViewModel(get(), get(), get()) }
    viewModel { FeedViewModel(get(), get(), get(), get()) }
    viewModel { ArtistDashboardViewModel(get(), get(), get()) }
    viewModel { CommentsViewModel(get(), get()) }
    single { SettingsViewModel(get(), get(), get(), get()) }
    viewModel { PlayerViewModel(get(), get(), get(), get(), get(), get(), get(), get(), Dispatchers.IO, get()) }
}
