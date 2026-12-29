/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.network.api

import android.util.Log
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.network.service.HttpService
import app.morphe.manager.network.utils.APIResponse
import app.morphe.manager.network.utils.hasStatus
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.GITHUB_API_HOST
import app.morphe.manager.util.GITHUB_HOST
import app.morphe.manager.util.GITLAB_HOST
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.SourceUrl
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.url
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A code host that takes a personal access token, with what differs between them about one.
 *
 * @param userUrl API address that answers with the account a token belongs to.
 * @param accountField Field of that answer holding the account name.
 * @param scope All a token needs for Morphe.
 * @param tokenPrefix What the host starts its tokens with.
 * @param createUrl Page of the host that makes a token, with [scope] already picked.
 * @param tokenFirst Whether a file is asked for with the token right away, rather than only once it
 *   is missing without one. Takes a host that says when it turns a token down, as the file is then
 *   asked for again without it.
 */
enum class TokenHost(
    val codeHost: CodeHost,
    val userUrl: String,
    val accountField: String,
    val scope: String,
    val tokenPrefix: String,
    val createUrl: String,
    val tokenFirst: Boolean
) {
    // The raw file host answers a stale token with 404 even on public files, so it cannot go first
    GITHUB(
        codeHost = CodeHost.GITHUB,
        userUrl = "https://$GITHUB_API_HOST/user",
        accountField = "login",
        scope = GITHUB_SCOPE,
        tokenPrefix = "ghp_",
        createUrl = "https://$GITHUB_HOST/settings/tokens/new?scopes=$GITHUB_SCOPE&description=$TOKEN_DESCRIPTION",
        tokenFirst = false
    ),

    // Without a token the pages answer for a private file with their sign-in page rather than an
    // error, which nothing tells from the file, so the token cannot wait for a miss
    GITLAB(
        codeHost = CodeHost.GITLAB,
        userUrl = "https://$GITLAB_HOST/api/v4/user",
        accountField = "username",
        scope = GITLAB_SCOPE,
        tokenPrefix = "glpat-",
        createUrl = "https://$GITLAB_HOST/-/user_settings/personal_access_tokens?name=$TOKEN_DESCRIPTION&scopes=$GITLAB_SCOPE",
        tokenFirst = true
    );

    companion object {
        fun of(codeHost: CodeHost?): TokenHost? = entries.firstOrNull { it.codeHost == codeHost }
    }
}

/** Pull request builds and the repositories the token can read. */
private const val GITHUB_SCOPE = "public_repo"

/** The API, which is all that serves a private file to a token. */
private const val GITLAB_SCOPE = "read_api"

private const val TOKEN_DESCRIPTION = "morphe-manager"

/** What a host says of a token, see [AccessTokens.check]. */
sealed interface TokenCheck {
    data class Valid(val account: String) : TokenCheck

    /** Expired, revoked or never valid. */
    data object Rejected : TokenCheck

    /** The host could not be asked, so the token may be fine. */
    data object Unreachable : TokenCheck
}

/** The saved [token] of [host] and the [url] that serves it a file, see [AccessTokens.routeFor]. */
data class TokenRoute(val host: TokenHost, val url: String, val token: String)

/** The personal access tokens of the code hosts, and the requests that carry them. */
class AccessTokens(
    @PublishedApi internal val client: HttpService,
    private val prefs: PreferencesManager
) {
    /**
     * Tokens the hosts have already turned down, kept so they are not sent again.
     *
     * Repeated failed authentications count against the caller and can get the address throttled,
     * which would be a worse outcome than simply falling back to the anonymous rate limit. Holding
     * the token itself rather than a flag means a newly entered one is tried again.
     */
    private val rejected = MutableStateFlow<Map<TokenHost, String>>(emptyMap())

    private fun saved(host: TokenHost) = when (host) {
        TokenHost.GITHUB -> prefs.gitHubPat
        TokenHost.GITLAB -> prefs.gitLabPat
    }

    /** The saved token of every host, empty for one that has none. */
    val savedTokens: Flow<Map<TokenHost, String>> =
        combine(TokenHost.entries.map { host -> saved(host).flow.map { host to it } }) { it.toMap() }

    /** The hosts that have turned down their saved token, which leaves requests going out without it. */
    val rejectedHosts: Flow<Set<TokenHost>> = combine(savedTokens, rejected) { saved, rejected ->
        saved.filter { [host, token] -> token.isNotBlank() && token == rejected[host] }.keys
    }

    /** The saved token of [host], unless there is none or the host has turned it down. */
    suspend fun usable(host: TokenHost): String? =
        saved(host).get().takeIf { it.isNotBlank() && it != rejected.value[host] }

    suspend fun save(tokens: Map<TokenHost, String>) = tokens.forEach { [host, token] -> saved(host).update(token) }

    suspend fun clear() = save(TokenHost.entries.associateWith { "" })

    /**
     * Where the usable token of its host reads the file [url] points at, or null when the link is
     * on no host with one or no token reaches the file.
     */
    suspend fun routeFor(url: String): TokenRoute? {
        val source = SourceUrl.parse(url) ?: return null
        val host = TokenHost.of(source.codeHost) ?: return null
        // Asked first, so a link is only worked out into its token address for a token to send there
        val token = usable(host) ?: return null
        return source.tokenUrl?.let { TokenRoute(host, it, token) }
    }

    /** Holds [token] back from later requests to [host], which has turned it down. */
    fun reject(host: TokenHost, token: String) {
        rejected.update { it + (host to token) }
        Log.w(LOG_TAG, "${host.codeHost.label} rejected the token")
    }

    /**
     * Requests [url] with the token of [host], and [anonymousUrl] without one when there is none
     * or the host turns it down: most endpoints answer without credentials, and a token that has
     * expired or been revoked should cost the lower rate limit rather than the endpoint itself.
     * Each request is sent as [configure] sets it up.
     */
    suspend inline fun <reified T> request(
        host: TokenHost,
        url: String,
        anonymousUrl: String = url,
        noinline configure: HttpRequestBuilder.() -> Unit = {}
    ): APIResponse<T> {
        val token = usable(host) ?: return client.request {
            configure()
            url(anonymousUrl)
        }

        val response: APIResponse<T> = client.request {
            configure()
            bearerAuth(token)
            url(url)
        }
        if (!response.hasStatus(HttpStatusCode.Unauthorized)) return response

        reject(host, token)
        return client.request {
            configure()
            url(anonymousUrl)
        }
    }

    /**
     * Asks [host] whose [token] is. A token it turns down is held back from later requests as one
     * found out along the way is, and one it accepts is sent again even if it was turned down before.
     */
    suspend fun check(host: TokenHost, token: String): TokenCheck {
        val response = client.request<JsonObject>(retryOn429 = false) {
            bearerAuth(token)
            url(host.userUrl)
        }
        return when {
            response is APIResponse.Success -> {
                val account = (response.data[host.accountField] as? JsonPrimitive)?.content
                    ?: return TokenCheck.Unreachable
                rejected.update { if (it[host] == token) it - host else it }
                TokenCheck.Valid(account)
            }
            response.hasStatus(HttpStatusCode.Unauthorized) -> {
                reject(host, token)
                TokenCheck.Rejected
            }
            else -> TokenCheck.Unreachable
        }
    }
}
