package com.example.myapplication.data

/**
 * Pure request-generation state machine for local reader loads. The latest
 * request always owns the visible state; late completions are ignored.
 */
class ReaderLoadCoordinator {
    var state: ReaderLoadState = ReaderLoadState.Idle
        private set

    private var nextGeneration = 0L

    @Synchronized
    fun begin(request: ReaderRequest): ReaderLoadToken {
        val token = ReaderLoadToken(request, ++nextGeneration)
        state = ReaderLoadState.Loading(request, token.generation)
        return token
    }

    @Synchronized
    fun complete(token: ReaderLoadToken, document: ReaderDocument): Boolean {
        if (!isCurrent(token) || document.id != token.request.id || document.source != token.request.source) {
            return false
        }
        state = ReaderLoadState.Content(token.request, document)
        return true
    }

    @Synchronized
    fun fail(token: ReaderLoadToken, message: String, contentSettings: Boolean = false): Boolean {
        if (!isCurrent(token)) return false
        state = ReaderLoadState.Error(token.request, message, contentSettings)
        return true
    }

    @Synchronized
    fun cancel(token: ReaderLoadToken): Boolean {
        if (!isCurrent(token)) return false
        state = ReaderLoadState.Idle
        return true
    }

    private fun isCurrent(token: ReaderLoadToken): Boolean {
        val loading = state as? ReaderLoadState.Loading ?: return false
        return loading.request == token.request && loading.generation == token.generation
    }
}
