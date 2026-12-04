package com.fritz.gilomonitor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
