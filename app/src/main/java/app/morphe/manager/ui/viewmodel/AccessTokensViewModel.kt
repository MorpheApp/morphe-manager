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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.api.AccessTokens
import app.morphe.manager.network.api.TokenCheck
import app.morphe.manager.network.api.TokenHost
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The token of one host as it is edited, with what the host made of it. */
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
 * The tokens of every host as their screen edits them, from the saved ones on until they are saved
 * again or the screen is left.
 */
class AccessTokensViewModel(
    private val tokens: AccessTokens,
    private val prefs: PreferencesManager
) : ViewModel() {
    // Null until the saved tokens are read
    private var forms by mutableStateOf<Map<TokenHost, TokenForm>?>(null)

    var shownHost by mutableStateOf(TokenHost.entries.first())

    var includeInExport by mutableStateOf(false)

    /** The form of the host shown, null until the saved tokens are read. */
    val shownForm: TokenForm? get() = forms?.get(shownHost)

    /** Whether a host is being asked about its token, which a save has to wait for. */
    val checking: Boolean get() = forms.orEmpty().values.any { it.checking }

    init {
        viewModelScope.launch {
            val saved = tokens.savedTokens.first()
            // The token that needs a look is the one to open on
            tokens.rejectedHosts.first().firstOrNull()?.let { shownHost = it }
            includeInExport = prefs.includeGitHubPatInExports.get()
            forms = TokenHost.entries.associateWith { TokenForm(saved[it].orEmpty()) }
        }
    }

    /** Asks the [host] about the token in its [form], so the screen says whose it is before anything is changed. */
    suspend fun check(host: TokenHost, form: TokenForm) = form.verdict { tokens.check(host, it) }

    /**
     * Saves the token of every host, checking each with its host first: one the host turns down is
     * not saved, while one it could not be asked about is, as it may well be fine.
     *
     * @param onSaved Called once they are.
     */
    fun save(onSaved: () -> Unit) = viewModelScope.launch {
        val edited = forms ?: return@launch
        val turnedDown = edited.entries.firstOrNull { [host, form] -> check(host, form) == TokenCheck.Rejected }
        // Opened rather than left out of the save, so it is plain which token holds it back
        if (turnedDown != null) {
            shownHost = turnedDown.key
        } else {
            store(edited.mapValues { it.value.token })
            onSaved()
        }
    }

    /** Takes away the saved token of the host shown, leaving the others as they were saved. */
    fun removeShown(onRemoved: () -> Unit) = viewModelScope.launch {
        store(forms.orEmpty().mapValues { [host, form] -> if (host == shownHost) "" else form.saved })
        onRemoved()
    }

    private suspend fun store(saved: Map<TokenHost, String>) {
        tokens.save(saved)
        prefs.includeGitHubPatInExports.update(includeInExport)
    }
}
