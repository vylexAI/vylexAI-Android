package com.vylexai.app.data.auth

import com.vylexai.app.data.worker.WorkerController
import com.vylexai.app.data.worker.WorkerStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * App-wide reaction to sign-in changes (VYLEX-23). When the user signs back in, the
 * "signed out" notification goes away and the provider loop resumes if its switch is on.
 * Sign-out itself is handled where it is detected: the worker stops its own loop.
 */
@Singleton
class SessionCoordinator @Inject constructor(
    private val tokens: AuthTokenStore,
    private val store: WorkerStore,
    private val controller: WorkerController,
    private val notifier: SignInNotifier
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            tokens.signedIn
                .drop(1) // only transitions, not the state at process start
                .filter { it }
                .collect {
                    notifier.cancel()
                    store.clearSignInNotified()
                    controller.resumeIfEnabled()
                }
        }
    }
}
