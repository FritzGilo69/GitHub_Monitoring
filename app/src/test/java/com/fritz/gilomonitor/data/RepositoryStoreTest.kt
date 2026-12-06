package com.fritz.gilomonitor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryStoreTest {
    @Test fun acceptsOwnerAndRepository() {
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("octocat/Hello-World"))
    }

    @Test fun acceptsHttpsAndGitHubWebUrls() {
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("https://github.com/octocat/Hello-World"))
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("https://www.github.com/octocat/Hello-World/"))
    }

    @Test fun stripsCloneSuffixAndDeepLinks() {
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("https://github.com/octocat/Hello-World.git"))
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("https://github.com/octocat/Hello-World/tree/main?tab=readme"))
        assertEquals("octocat/Hello-World", RepositoryStore.normalize("git@github.com:octocat/Hello-World.git"))
    }

    @Test fun rejectsMalformedRepositoryReferences() {
        assertNull(RepositoryStore.normalize(""))
        assertNull(RepositoryStore.normalize("https://github.com/octocat"))
        assertNull(RepositoryStore.normalize("https://example.com/octocat/Hello-World"))
        assertNull(RepositoryStore.normalize("owner/../repo"))
    }

    @Test fun matchesRepoAndBranchScopedCacheKeysWithoutColliding() {
        assertTrue(RepositoryStore.isRepositoryCacheKey("state:octocat/Hello-World", "octocat/Hello-World"))
        assertTrue(RepositoryStore.isRepositoryCacheKey("branch_state:octocat/Hello-World:main", "octocat/Hello-World"))
        assertTrue(RepositoryStore.isRepositoryCacheKey("notified_failure_run:Octocat/Hello-World:feature/ci", "octocat/Hello-World"))
        assertTrue(RepositoryStore.isRepositoryCacheKey("apk:octocat/Hello-World:42", "octocat/Hello-World"))

        assertFalse(RepositoryStore.isRepositoryCacheKey("names", "octocat/Hello-World"))
        assertFalse(RepositoryStore.isRepositoryCacheKey("state:octocat/Hello-World-2", "octocat/Hello-World"))
        assertFalse(RepositoryStore.isRepositoryCacheKey("branch_state:octocat/Hello-World-2:main", "octocat/Hello-World"))
    }
}
