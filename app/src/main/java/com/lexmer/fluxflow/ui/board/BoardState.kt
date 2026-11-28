package com.lexmer.fluxflow.ui.board

internal data class BoardUiState<F, T>(
    val filter: F,
    val rows: List<T> = emptyList(),
    val isOnline: Boolean,
    val isLoading: Boolean = false,
    val error: BoardError? = null,
) {
    fun loading(filter: F) = copy(
        filter = filter,
        rows = if (filter == this.filter) rows else emptyList(),
        isLoading = true,
        error = null,
    )

    fun selectOffline(filter: F) = copy(filter = filter, rows = emptyList(), error = null)

    fun connection(online: Boolean) = copy(isOnline = online, isLoading = false, error = null)
}

internal enum class BoardError { LOAD_FAILED }

internal sealed interface BoardIntent<out F> {
    data class SelectFilter<F>(val filter: F) : BoardIntent<F>
    data object Refresh : BoardIntent<Nothing>
}

internal sealed interface LoadResult<out T> {
    data class Loaded<T>(val rows: List<T>) : LoadResult<T>
    data object Failed : LoadResult<Nothing>
}

internal fun <F, T> BoardUiState<F, T>.complete(result: LoadResult<T>): BoardUiState<F, T> =
    when (result) {
        is LoadResult.Loaded -> copy(rows = result.rows, isLoading = false, error = null)
        LoadResult.Failed -> copy(isLoading = false, error = BoardError.LOAD_FAILED)
    }
