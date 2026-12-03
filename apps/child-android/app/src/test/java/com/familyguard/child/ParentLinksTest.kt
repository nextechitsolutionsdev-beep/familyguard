package com.familyguard.child

import com.familyguard.child.ui.ParentLinks
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentLinksTest {
    private val server = "https://guard.nextechitsolutions.com"

    @Test fun ownPagesStayInside() {
        assertTrue(ParentLinks.isInternal("https://guard.nextechitsolutions.com/children/abc/apps", server))
        assertTrue(ParentLinks.isInternal("https://GUARD.nextechitsolutions.com/", server))
    }

    @Test fun everythingElseOpensInTheBrowser() {
        assertFalse(ParentLinks.isInternal("https://evil.example/guard.nextechitsolutions.com", server))
        assertFalse(ParentLinks.isInternal("http://guard.nextechitsolutions.com/", server)) // not https
        assertFalse(ParentLinks.isInternal("https://guard.nextechitsolutions.com.evil.example/", server))
        assertFalse(ParentLinks.isInternal("not a url", server))
    }
}
