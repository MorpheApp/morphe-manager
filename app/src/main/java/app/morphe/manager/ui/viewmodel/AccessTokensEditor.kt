/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.api.AccessTokens
import app.morphe.manager.network.api.TokenCheck
import app.morphe.manager.network.api.TokenHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The token of one host as the access tokens dialog edits it, with what the host made of it. */
@Stable
class TokenForm(val saved: String) {
    val input = TextFieldState(saved)

    // Tagged with the token it was made for, so editing the field leaves it behind
    private var lastCheck by mutableStateOf<Pair<String, TokenCheck>?>(null)

    var checking by mutableStateOf(false)
        private set

    val token: String get() = input.text.trim().toString()

    val check: TokenCheck? get() = lastCheck?.takeIf { it.first == token }?.second

    /** What the host makes of the token in the field, asked once for each, or null for an empty field. */
    suspend fun verdict(ask: suspend (String) -> TokenCheck): TokenCheck? {
        val asked = token
        if (asked.isEmpty()) return null
        check?.let { return it }

        checking = true
        return try {
            ask(asked).also { lastCheck = asked to it }
        } finally {
            checking = false
        }
    }
}

/**
 * The tokens of every host as the access tokens dialog edits them, from the saved ones on until
 * they are saved again or the dialog is left.
 *
 * @param scope Scope a save runs in, which outlives the dialog closing on it.
 * @param onDone Called once the tokens are saved, which closes the dialog.
 */
@Stable
class AccessTokensEditor(
    private val tokens: AccessTokens,
    private val prefs: PreferencesManager,
    private val scope: CoroutineScope,
    saved: Map<TokenHost, String>,
    initialHost: TokenHost,
    includeInExport: Boolean,
    private val onDone: () -> Unit
) {
    val forms: Map<TokenHost, TokenForm> = TokenHost.entries.associateWith { TokenForm(saved[it].orEmpty()) }

    var shownHost by mutableStateOf(initialHost)

    var includeInExport by mutableStateOf(includeInExport)

    val shownForm: TokenForm get() = forms.getValue(shownHost)

    /** Whether a host is being asked about its token, which a save has to wait for. */
    val checking: Boolean get() = forms.values.any { it.checking }

    /** Asks the host shown about the token in its field, so the dialog says whose it is before anything is changed. */
    suspend fun checkShown() {
        val host = shownHost
        forms.getValue(host).verdict { tokens.check(host, it) }
    }

    /**
     * Saves the token of every host, checking each with its host first: one the host turns down is
     * not saved, while one it could not be asked about is, as it may well be fine.
     */
    fun save() = scope.launch {
        val turnedDown = forms.entries.firstOrNull { (host, form) ->
            form.verdict { tokens.check(host, it) } == TokenCheck.Rejected
        }
        // Opened rather than left out of the save, so it is plain which token holds it back
        if (turnedDown != null) shownHost = turnedDown.key
        else store(forms.mapValues { it.value.token })
    }

    /** Takes away the saved token of the host shown, leaving the others as they were saved. */
    fun removeShown() = scope.launch {
        store(forms.mapValues { (host, form) -> if (host == shownHost) "" else form.saved })
    }

    private suspend fun store(saved: Map<TokenHost, String>) {
        tokens.save(saved)
        prefs.includeGitHubPatInExports.update(includeInExport)
        onDone()
    }
}
