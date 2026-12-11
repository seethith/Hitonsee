package com.par9uet.jm.core.network

/** The requested toggle was rejected locally because the server confirmed the opposite direction. */
internal class FavoriteToggleMismatch(val collected: Boolean) : IllegalStateException()
