/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.databaseModule
import app.morphe.manager.di.httpModule
import app.morphe.manager.di.managerModule
import app.morphe.manager.di.preferencesModule
import app.morphe.manager.di.repositoryModule
import app.morphe.manager.di.serviceModule
import app.morphe.manager.di.workerModule
import app.morphe.manager.domain.bundles.BundleUpdateResult
import app.morphe.manager.domain.bundles.PatchBundleSource
import app.morphe.manager.domain.bundles.RemotePatchBundle
import app.morphe.manager.domain.bundles.RemoteSourceRejection
import app.morphe.manager.domain.bundles.RemoteUrlCheck
import app.morphe.manager.domain.bundles.makeBundlesDeletable
import app.morphe.manager.domain.bundles.makeReplaceable
import app.morphe.manager.domain.manager.AutoUpdates
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.PatchBundleRepository.BundleState
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.domain.repository.PatchBundleRepository.LocalFileCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.named
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The repository on its real dependencies, with only the network answered from [pages]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PatchBundleRepositoryTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private val pages = ConcurrentHashMap<String, ByteArray>()
    private val requests = ConcurrentHashMap<String, AtomicInteger>()

    // Holds back every download until opened
    @Volatile
    private var downloads = CountDownLatch(0)

    // Holds back the manifest of every source until opened
    @Volatile
    private var manifests = CountDownLatch(0)

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.toString()
        requests.getOrPut(url, ::AtomicInteger).incrementAndGet()
        (if (url.endsWith(".mpp")) downloads else manifests).await(10, TimeUnit.SECONDS)
        val body = pages[url]
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(if (body != null) 200 else 404)
            .message("")
            .body((body ?: ByteArray(0)).toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private val koin = koinApplication {
        allowOverride(true)
        androidContext(app)
        modules(
            httpModule, preferencesModule, repositoryModule, serviceModule, managerModule, workerModule, databaseModule,
            module {
                single { client }
                single { Room.inMemoryDatabaseBuilder(get<Context>(), AppDatabase::class.java).build() }
                // One whose sources nobody has read
                factoryOf(::PatchBundleRepository) { named("unread") }
            }
        )
    }.koin

    private val repository: PatchBundleRepository = koin.get()
    private val prefs: PreferencesManager = koin.get()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20.seconds, block) }

    private fun bundle(content: Int) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(ByteArray(1024) { content.toByte() })
            zip.closeEntry()
        }
    }.toByteArray()

    /** Publishes [version] of the source [name] at [link], which it is added by, and returns that. */
    private fun publish(
        name: String,
        version: String = "1.0.0",
        link: String = "https://$name.example.com/patches-bundle.json"
    ): String {
        val download = "https://$name.example.com/$version.mpp"
        pages[link] = """{"download_url":"$download","created_at":"2026-01-01T00:00:00","description":"","version":"$version"}"""
            .toByteArray()
        pages[download] = bundle(version.hashCode())
        return link
    }

    private fun source(uid: Int) =
        (repository.bundleState.value as? BundleState.Ready)?.sources?.get(uid) as? RemotePatchBundle

    private suspend fun awaitResult() =
        repository.bundleUpdateProgress.first { it != null && it.result != BundleUpdateResult.None }!!.result

    private suspend fun awaitInstalled(uid: Int, version: String) = repository.bundleState.first { state ->
        val source = (state as? BundleState.Ready)?.sources?.get(uid) as? RemotePatchBundle
        source?.installedVersionSignature == version
    }

    private suspend fun addSource(name: String): Int {
        val uid = repository.createRemotes(listOf(publish(name))).single()
        awaitInstalled(uid, "1.0.0")
        repository.isUpdatingBundles.first { !it }
        return uid
    }

    /** Puts the device on mobile data with the updates held to Wi-Fi. */
    private suspend fun spareMobileData() {
        val connectivityManager = app.getSystemService(ConnectivityManager::class.java)
        val mobileData = ShadowNetworkCapabilities.newInstance()
        shadowOf(mobileData).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(connectivityManager).setNetworkCapabilities(connectivityManager.activeNetwork, mobileData)
        prefs.autoUpdates.update(AutoUpdates.WIFI_ONLY)
    }

    @BeforeTest
    fun setUp() = test {
        repository.reload()
        repository.awaitReady()
    }

    @AfterTest
    fun cleanUp() {
        downloads.countDown()
        manifests.countDown()
        koin.close()
        app.dataDir.makeBundlesDeletable()
    }

    @Test
    fun `what an app may be patched from waits for the sources to be read`() = test {
        val unread = koin.get<PatchBundleRepository>(named("unread"))
        val offered = async { unread.offeredBundleInfo("com.example.app", version = null) }
        assertNull(withTimeoutOrNull(300.milliseconds) { offered.await() })

        unread.reload()
        offered.await()
    }

    @Test
    fun `an added source is downloaded and shown with its version`() = test {
        val uid = repository.createRemotes(listOf(publish("one"))).single()

        assertEquals(BundleUpdateResult.Success, awaitResult())
        awaitInstalled(uid, "1.0.0")
        assertTrue(source(uid)!!.patchesJarFile.exists())
        assertTrue(repository.activeUpdateUidsFlow.first { it.isEmpty() }.isEmpty())
    }

    @Test
    fun `a source that cannot be reached is reported beside the ones that can`() = test {
        val [broken, working] = repository.createRemotes(
            listOf("https://gone.example.com/patches-bundle.json", publish("one"))
        )
        awaitInstalled(working, "1.0.0")

        assertEquals(setOf(broken), repository.metadataFetchErrors.value.keys)
        assertIs<PatchBundleSource.State.Missing>(source(broken)!!.state)
    }

    @Test
    fun `an invalid, blocked or known link is turned down for its own reason`() = test {
        val link = publish("one")
        val uid = addSource("one")

        fun reason(url: String) = assertIs<RemoteUrlCheck.Rejected>(repository.checkRemoteUrl(url)).reason
        assertEquals(RemoteSourceRejection.Invalid, reason("https://github.com/owner"))
        assertEquals(RemoteSourceRejection.Duplicate, reason(link.replace("one.", "ONE.")))
        assertEquals(RemoteSourceRejection.Duplicate, reason("github.com/MorpheApp/morphe-patches"))
        assertIs<RemoteUrlCheck.Accepted>(repository.checkRemoteUrl(link, replacing = source(uid)))
        assertEquals(uid, repository.existingSourceUid(link))
        assertEquals(DEFAULT_SOURCE_UID, repository.existingSourceUid("github.com/MorpheApp/morphe-patches"))
        assertNull(repository.existingSourceUid("https://two.example.com/patches-bundle.json"))
    }

    @Test
    fun `a blocked repository is turned down and marked where it is a source already`() = test {
        val uid = repository.createRemotes(listOf("github.com/owner/blocked")).single()
        prefs.blocklistCache.update("""[{"provider":"github","repo":"Owner/Blocked"}]""")
        koin.get<BlocklistRepository>().loadFromCache()

        assertEquals(setOf(uid), repository.blockedSources.first { it.isNotEmpty() }.keys)
        assertEquals(
            RemoteUrlCheck.Rejected(RemoteSourceRejection.Blocked),
            repository.checkRemoteUrl("https://github.com/owner/blocked/tree/dev")
        )
    }

    @Test
    fun `the same link given twice adds one source`() = test {
        val link = publish("one")
        val uid = repository.createRemotes(listOf(link, link)).single()
        // A download still running would write its bundle after the clean up
        awaitInstalled(uid, "1.0.0")
    }

    @Test
    fun `an update asked for again while it runs is not run twice`() = test {
        val uid = addSource("one")
        publish("one", "2.0.0")
        downloads = CountDownLatch(1)

        repository.updateCheck(allowUnsafeNetwork = true)
        repository.activeUpdateUidsFlow.first { uid in it }
        repository.updateCheck(allowUnsafeNetwork = true)
        downloads.countDown()
        repository.activeUpdateUidsFlow.first { it.isEmpty() }
        repository.isUpdatingBundles.first { !it }

        assertEquals(2, requests["https://one.example.com/patches-bundle.json"]!!.get())
    }

    @Test
    fun `an update that waited for another one does not download its bundles again`() = test {
        val uid = addSource("one")
        source(uid)!!.makeReplaceable()
        publish("one", "2.0.0")
        downloads = CountDownLatch(1)

        repository.updateCheck(allowUnsafeNetwork = true)
        repository.activeUpdateUidsFlow.first { uid in it }
        // Undispatched, so it is waiting on the running update before the download goes on
        val following = launch(start = CoroutineStart.UNDISPATCHED) {
            repository.updateCheckAndAwait(allowUnsafeNetwork = true)
        }
        downloads.countDown()
        following.join()
        awaitInstalled(uid, "2.0.0")

        // One download takes several requests, as many for either version
        assertEquals(
            requests["https://one.example.com/1.0.0.mpp"]!!.get(),
            requests["https://one.example.com/2.0.0.mpp"]!!.get()
        )
    }

    @Test
    fun `an update asked for while another source updates follows it`() = test {
        downloads = CountDownLatch(1)
        val first = repository.createRemotes(listOf(publish("one"))).single()
        repository.activeUpdateUidsFlow.first { first in it }
        val second = repository.createRemotes(listOf(publish("two"))).single()
        downloads.countDown()

        awaitInstalled(first, "1.0.0")
        awaitInstalled(second, "1.0.0")
    }

    @Test
    fun `only a source that changes its channel is downloaded again`() = test {
        val uid = addSource("one")
        downloads = CountDownLatch(1)

        repository.setUsePrerelease(setOf(uid), false)
        repository.setUsePrerelease(setOf(uid), true)
        repository.activeUpdateUidsFlow.first { uid in it }
        downloads.countDown()
        repository.activeUpdateUidsFlow.first { it.isEmpty() }
        repository.isUpdatingBundles.first { !it }

        assertTrue(uid.toString() in prefs.bundlePrereleasesEnabled.get())
        assertEquals(2, requests["https://one.example.com/patches-bundle.json"]!!.get())
    }

    @Test
    fun `removing a source stops its download and leaves nothing behind`() = test {
        downloads = CountDownLatch(1)
        val uid = repository.createRemotes(listOf(publish("one"))).single()
        repository.activeUpdateUidsFlow.first { uid in it }
        val directory = source(uid)!!.patchesJarFile.parentFile!!
        repository.remove(source(uid)!!)
        repository.bundleState.first { (it as? BundleState.Ready)?.sources?.containsKey(uid) == false }

        // Neither running nor shown as failed
        assertNull(repository.bundleUpdateProgress.value)
        assertTrue(!directory.exists())
    }

    @Test
    fun `removing one of the sources updating leaves nothing of it behind`() = test {
        manifests = CountDownLatch(1)
        val links = listOf(publish("one"), publish("two"))
        val [removed, kept] = repository.createRemotes(links)
        repository.activeUpdateUidsFlow.first { removed in it }
        while (requests[links.first()] == null) delay(10.milliseconds)
        val directory = source(removed)!!.patchesJarFile.parentFile!!
        repository.remove(source(removed)!!)
        repository.bundleState.first { (it as? BundleState.Ready)?.sources?.containsKey(removed) == false }
        manifests.countDown()
        awaitInstalled(kept, "1.0.0")
        repository.isUpdatingBundles.first { !it }

        assertTrue(!directory.exists())
    }

    @Test
    fun `a link changed during an update is the one downloaded from`() = test {
        manifests = CountDownLatch(1)
        val [changed, other] = repository.createRemotes(listOf(publish("one"), publish("two")))
        repository.activeUpdateUidsFlow.first { changed in it }
        repository.changeRemoteLink(source(changed)!!, publish("three", "3.0.0"))
        repository.bundleState.first { source(changed)?.endpoint?.contains("three") == true }
        manifests.countDown()

        awaitInstalled(changed, "3.0.0")
        awaitInstalled(other, "1.0.0")
    }

    @Test
    fun `an update held to checking leaves the version found waiting`() = test {
        val uid = addSource("one")
        publish("one", "2.0.0")
        prefs.autoUpdates.update(AutoUpdates.CHECK_ONLY)
        repository.updateCheck()

        assertEquals("2.0.0", repository.pendingUpdates.first { uid in it }[uid])
        assertEquals("1.0.0", source(uid)!!.installedVersionSignature)
    }

    @Test
    fun `a changelog read before a release lists it once the release is found`() = test {
        val repo = "https://raw.githubusercontent.com/one/patches/main"
        val link = "$repo/patches-bundle.json"
        val changelog = "$repo/CHANGELOG.md"
        val before = "# 1.0.0 (2026-01-01)\n\n### Features\n\n* First\n"
        pages[changelog] = before.toByteArray()
        val uid = repository.createRemotes(listOf(publish("one", link = link))).single()
        awaitInstalled(uid, "1.0.0")
        assertEquals(listOf("1.0.0"), source(uid)!!.fetchChangelogEntries().map { it.version })

        publish("one", "2.0.0", link)
        pages[changelog] = "# 2.0.0 (2026-01-02)\n\n### Features\n\n* Second\n\n$before".toByteArray()
        // Kept while nothing tells of the release
        assertEquals(listOf("1.0.0"), source(uid)!!.fetchChangelogEntries().map { it.version })

        source(uid)!!.checkLatestReleaseInfo()
        assertEquals(listOf("2.0.0", "1.0.0"), source(uid)!!.fetchChangelogEntries().map { it.version })
    }

    @Test
    fun `only what the user asks of a source is downloaded on spared mobile data`() = test {
        spareMobileData()
        val uid = addSource("one")
        source(uid)!!.makeReplaceable()
        publish("one", "2.0.0")
        source(uid)!!.clearChangelogCache()

        repository.updateCheckAndAwait()
        assertEquals("2.0.0", repository.pendingUpdates.value[uid])
        assertEquals("1.0.0", source(uid)!!.installedVersionSignature)

        repository.updateOrRepair(listOf(source(uid)!!))
        awaitInstalled(uid, "2.0.0")
    }

    @Test
    fun `a source added during an update is downloaded beside a check held to less`() = test {
        val switchedOff = addSource("off")
        repository.disable(source(switchedOff)!!)
        repository.bundleState.first { source(switchedOff)?.enabled == false }
        spareMobileData()
        downloads = CountDownLatch(1)

        val first = repository.createRemotes(listOf(publish("one"))).single()
        repository.activeUpdateUidsFlow.first { first in it }
        repository.disable(source(switchedOff)!!)
        val second = repository.createRemotes(listOf(publish("two"))).single()
        downloads.countDown()

        awaitInstalled(first, "1.0.0")
        awaitInstalled(second, "1.0.0")
    }

    @Test
    fun `an update that reaches no source does not call them up to date`() = test {
        addSource("one")
        pages.clear()

        repository.updateCheckAndAwait(reportUpToDate = false)

        val ended = repository.bundleUpdateProgress.value
        assertEquals(BundleUpdateResult.Error, ended?.result)
        assertEquals(ended?.total, ended?.failed)
    }

    @Test
    fun `an update with nothing new counts the sources it could not reach`() = test {
        addSource("one")
        val broken = addSource("two")
        pages.remove("https://two.example.com/patches-bundle.json")

        repository.updateCheckAndAwait()

        val ended = repository.bundleUpdateProgress.value
        // Nothing is published for the default source either
        assertEquals(setOf(DEFAULT_SOURCE_UID, broken), repository.metadataFetchErrors.value.keys)
        assertEquals(BundleUpdateResult.NoUpdates, ended?.result)
        assertEquals(3, ended?.total)
        assertEquals(2, ended?.failed)
    }

    @Test
    fun `an update found earlier keeps waiting while its source cannot be reached`() = test {
        val uid = addSource("one")
        spareMobileData()
        // A check right before finds nothing, which must not hide the release that follows it
        repository.updateCheckAndAwait()
        assertNull(repository.pendingUpdates.value[uid])

        val link = publish("one", "2.0.0")
        repository.updateCheckAndAwait()
        assertEquals("2.0.0", repository.pendingUpdates.value[uid])

        pages.remove(link)
        repository.updateCheckAndAwait()
        assertEquals("2.0.0", repository.pendingUpdates.value[uid])

        repository.updateCheckAndAwait(allowUnsafeNetwork = true)
        assertEquals("2.0.0", repository.pendingUpdates.value[uid])
    }

    // The getter of the property the IDE suggests is protected
    @Suppress("UsePropertyAccessSyntax")
    @Test
    fun `an update without a connection says so`() = test {
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setDefaultNetworkActive(false)
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        repository.updateCheckAndAwait()

        assertEquals(BundleUpdateResult.NoInternet, repository.bundleUpdateProgress.value?.result)
    }

    @Test
    fun `a build records its sources in the order the user arranged them`() = test {
        val first = addSource("first")
        val second = addSource("second")
        val selection = mapOf(first to setOf("a"), second to setOf("b"))

        repository.reorderBundles(listOf(second, first))
        repository.sources.first { sources -> sources.map { it.uid }.indexOf(second) < sources.map { it.uid }.indexOf(first) }

        assertEquals(listOf(second, first), repository.snapshotSelection(selection).bundles.map { it.bundleUid })
    }

    @Test
    fun `a local file is a source of its own once`() = test {
        val file = bundle(1)
        assertIs<LocalFileCheck.New>(repository.checkLocal(null) { file.inputStream() })

        val uid = assertNotNull(repository.createLocal { file.inputStream() })
        repository.bundleState.first { (it as? BundleState.Ready)?.sources?.containsKey(uid) == true }

        assertEquals(LocalFileCheck.Duplicate, repository.checkLocal(null) { file.inputStream() })
    }

    @Test
    fun `a file that is no bundle adds no source`() = test {
        assertNull(repository.createLocal { "not a zip".byteInputStream() })
        assertEquals(setOf(DEFAULT_SOURCE_UID), repository.awaitReady().sources.keys)
    }
}
