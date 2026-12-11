/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import kotlin.test.*

/**
 * Every reading of a source link goes through [SourceUrl], so the repository, owner and branch it
 * finds decide the page, avatar, blocklist key and prerelease switch of a source alike.
 */
class SourceUrlTest {

    private fun parse(url: String) = assertNotNull(SourceUrl.parse(url))

    @Test
    fun `raw github link names its repository and branch`() {
        val source = parse("https://raw.githubusercontent.com/Owner/repo/dev/patches-bundle.json")
        assertEquals(CodeHost.GITHUB, source.codeHost)
        assertEquals("https://github.com/Owner/repo", source.repositoryUrl)
        assertEquals("github=Owner/repo", source.repositoryKey)
        assertEquals("dev", source.branch)
    }

    @Test
    fun `raw github link pinned through refs heads names no branch`() {
        val source = parse("https://raw.githubusercontent.com/owner/repo/refs/heads/main/patches-bundle.json")
        assertNull(source.branch)
        assertEquals("github=owner/repo", source.repositoryKey)
    }

    @Test
    fun `github page names its branch only through tree or blob`() {
        assertEquals("beta", parse("https://github.com/owner/repo/tree/beta/bundle").branch)
        assertEquals("main", parse("https://github.com/owner/repo/blob/main/patches-bundle.json").branch)
        assertNull(parse("https://github.com/owner/repo").branch)
    }

    @Test
    fun `github pull request keeps its repository`() {
        val source = parse("https://github.com/MorpheApp/morphe-patches/pull/4915")
        assertEquals("github=MorpheApp/morphe-patches", source.repositoryKey)
        assertNull(source.branch)
    }

    @Test
    fun `gitlab raw link names its repository and branch`() {
        val source = parse("https://gitlab.com/owner/repo/-/raw/dev/patches-bundle.json")
        assertEquals(CodeHost.GITLAB, source.codeHost)
        assertEquals("https://gitlab.com/owner/repo", source.repositoryUrl)
        assertEquals("gitlab=owner/repo", source.repositoryKey)
        assertEquals("dev", source.branch)
    }

    @Test
    fun `gitlab link without a raw file names no branch`() {
        assertNull(parse("https://gitlab.com/owner/repo/-/raw").branch)
        assertNull(parse("https://gitlab.com/owner/repo").branch)
    }

    @Test
    fun `gitlab repository in nested groups keeps its whole path`() {
        val source = parse("https://gitlab.com/group/subgroup/repo/-/raw/dev/patches-bundle.json")
        assertEquals("group/subgroup", source.owner)
        assertEquals("repo", source.repo)
        assertEquals("https://gitlab.com/group/subgroup/repo", source.repositoryUrl)
        assertEquals("gitlab=group/subgroup/repo", source.repositoryKey)
        assertEquals("dev", source.branch)
        assertEquals("https://unavatar.io/gitlab/group", source.ownerAvatarUrl)
        assertEquals("gitlab=group/subgroup/repo", parse("https://gitlab.com/group/subgroup/repo").repositoryKey)
    }

    private fun tokenUrl(url: String) = parse(url).tokenUrl

    @Test
    fun `raw github link takes a token itself, other github links take none`() {
        val raw = "https://raw.githubusercontent.com/owner/repo/dev/patches-bundle.json"
        assertEquals(raw, tokenUrl(raw))
        assertNull(tokenUrl("https://github.com/owner/repo/releases/download/v1.0.0/patches.mpp"))
    }

    @Test
    fun `gitlab raw file is read by a token through the api`() {
        assertEquals(
            "https://gitlab.com/api/v4/projects/owner%2Frepo/repository/files/patches-bundle.json/raw?ref=dev",
            tokenUrl("https://gitlab.com/owner/repo/-/raw/dev/patches-bundle.json?inline=false")
        )
        assertEquals(
            "https://gitlab.com/api/v4/projects/group%2Fsubgroup%2Frepo/repository/files/bundles%2Fmy%20bundle.json/raw?ref=main",
            tokenUrl("https://gitlab.com/group/subgroup/repo/-/raw/main/bundles/my%20bundle.json")
        )
    }

    @Test
    fun `gitlab release asset is read by a token through the api`() {
        assertEquals(
            "https://gitlab.com/api/v4/projects/owner%2Frepo/releases/v1.0.0/downloads/bin/patches.mpp",
            tokenUrl("https://gitlab.com/owner/repo/-/releases/v1.0.0/downloads/bin/patches.mpp")
        )
        assertEquals(
            "https://gitlab.com/api/v4/projects/owner%2Frepo/releases/permalink/latest/downloads/patches.mpp",
            tokenUrl("https://gitlab.com/owner/repo/-/releases/permalink/latest/downloads/patches.mpp")
        )
    }

    @Test
    fun `gitlab api link takes a token itself`() {
        val api = "https://gitlab.com/api/v4/projects/owner%2Frepo/packages/generic/patches/1.0.0/patches.mpp"
        assertEquals(api, tokenUrl(api))
    }

    @Test
    fun `links no token reaches have no token address`() {
        assertNull(tokenUrl("https://gitlab.com/owner/repo"))
        assertNull(tokenUrl("https://gitlab.com/owner/repo/-/releases/v1.0.0"))
        assertNull(tokenUrl("https://gitlab.com/owner/repo/-/raw/dev"))
        assertNull(tokenUrl("https://codeberg.org/owner/repo/raw/branch/dev/patches-bundle.json"))
        assertNull(tokenUrl("https://example.com/patches/bundle.json"))
    }

    @Test
    fun `codeberg raw and source links name their repository and branch`() {
        val source = parse("https://codeberg.org/owner/repo/raw/branch/dev/patches-bundle.json")
        assertEquals(CodeHost.CODEBERG, source.codeHost)
        assertEquals("https://codeberg.org/owner/repo", source.repositoryUrl)
        assertEquals("codeberg=owner/repo", source.repositoryKey)
        assertEquals("dev", source.branch)
        assertEquals("main", parse("https://codeberg.org/owner/repo/src/branch/main/bundle").branch)
    }

    @Test
    fun `codeberg link on a tag or without a branch names no branch`() {
        assertNull(parse("https://codeberg.org/owner/repo/raw/tag/v1.0.0/patches-bundle.json").branch)
        assertNull(parse("https://codeberg.org/owner/repo/raw/branch").branch)
        assertNull(parse("https://codeberg.org/owner/repo").branch)
    }

    @Test
    fun `owner is known before the repository is typed`() {
        val source = parse("https://github.com/owner")
        assertEquals("owner", source.owner)
        assertNull(source.repo)
        assertNull(source.repositoryKey)
    }

    @Test
    fun `host is lowercased`() {
        assertEquals(CodeHost.GITHUB, parse("https://GitHub.com/owner/repo").codeHost)
    }

    @Test
    fun `other hosts have no repository`() {
        val source = parse("https://example.com/owner/repo/main/patches-bundle.json")
        assertNull(source.codeHost)
        assertNull(source.owner)
        assertNull(source.repositoryKey)
        assertNull(source.branch)
    }

    @Test
    fun `link without a host is not parsed`() {
        assertNull(SourceUrl.parse("github.com/owner/repo"))
        assertNull(SourceUrl.parse("not a url"))
    }

    private fun normalize(input: String) = SourceUrl.normalizeBundleUrl(input)

    @Test
    fun `github repository resolves to the default bundle on the stable branch`() {
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/main/patches-bundle.json",
            normalize("github.com/owner/repo")
        )
    }

    @Test
    fun `github tree and blob pages resolve to their raw file`() {
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/dev/patches-bundle.json",
            normalize("https://github.com/owner/repo/tree/dev")
        )
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/dev/bundles/custom.json",
            normalize("https://github.com/owner/repo/blob/dev/bundles/custom.json")
        )
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/main/patches-bundle.json",
            normalize("https://github.com/owner/repo/blob/main")
        )
    }

    @Test
    fun `github pull request link is kept`() {
        assertEquals("https://github.com/owner/repo/pull/12", normalize("https://github.com/owner/repo/pull/12"))
    }

    @Test
    fun `gitlab pages resolve to their raw file`() {
        assertEquals(
            "https://gitlab.com/owner/repo/-/raw/main/patches-bundle.json",
            normalize("https://gitlab.com/owner/repo")
        )
        assertEquals(
            "https://gitlab.com/owner/repo/-/raw/dev/patches-bundle.json",
            normalize("https://gitlab.com/owner/repo/-/tree/dev")
        )
        assertEquals(
            "https://gitlab.com/owner/repo/-/raw/dev/bundle.json?inline=false",
            normalize("https://gitlab.com/owner/repo/-/raw/dev/bundle.json?inline=false")
        )
    }

    @Test
    fun `gitlab page in nested groups resolves to its raw file`() {
        assertEquals(
            "https://gitlab.com/group/subgroup/repo/-/raw/main/patches-bundle.json",
            normalize("https://gitlab.com/group/subgroup/repo")
        )
        assertEquals(
            "https://gitlab.com/group/subgroup/repo/-/raw/dev/patches-bundle.json",
            normalize("https://gitlab.com/group/subgroup/repo/-/tree/dev")
        )
    }

    @Test
    fun `codeberg pages resolve to their raw file`() {
        assertEquals(
            "https://codeberg.org/owner/repo/raw/branch/main/patches-bundle.json",
            normalize("codeberg.org/owner/repo")
        )
        assertEquals(
            "https://codeberg.org/owner/repo/raw/branch/dev/patches-bundle.json",
            normalize("https://codeberg.org/owner/repo/src/branch/dev")
        )
        assertEquals(
            "https://codeberg.org/owner/repo/raw/branch/dev/bundles/custom.json",
            normalize("https://codeberg.org/owner/repo/src/branch/dev/bundles/custom.json")
        )
        assertEquals(
            "https://codeberg.org/owner/repo/raw/tag/v1.0.0/patches-bundle.json",
            normalize("https://codeberg.org/owner/repo/raw/tag/v1.0.0/patches-bundle.json")
        )
    }

    @Test
    fun `raw and other links keep their json file, query and port`() {
        assertEquals(
            "https://raw.githubusercontent.com/owner/repo/dev/bundle.json",
            normalize("https://raw.githubusercontent.com/owner/repo/dev/bundle.json")
        )
        assertEquals(
            "https://example.com:8443/patches/bundle.json?v=2",
            normalize("http://example.com:8443/patches/bundle.json?v=2")
        )
    }

    @Test
    fun `links that cannot name a bundle are rejected`() {
        assertFailsWith<IllegalArgumentException> { normalize("https://github.com/owner") }
        assertFailsWith<IllegalArgumentException> { normalize("https://raw.githubusercontent.com/owner/repo") }
        assertFailsWith<IllegalArgumentException> { normalize("https://example.com/patches/bundle.zip") }
    }
}
