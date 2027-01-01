package eu.clearpass.app.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebHostTest {
    @Test fun findsTheHost() {
        for (address in listOf("bank.example", "https://bank.example", "HTTPS://WWW.Bank.Example/login?a=b#c", "http://bank.example:8080/", " bank.example. ", "https://me:pw@bank.example/")) {
            assertEquals(address, "bank.example", hostOf(address))
        }
        assertEquals("xn--mnchen-3ya.example", hostOf("https://münchen.example"))
        assertEquals("192.168.0.1", hostOf("http://192.168.0.1:5000/x"))
        assertEquals("localhost", hostOf("localhost:3000"))
    }

    /** Java reads them by an old rule, as another site than browsers do: straße as strasse. */
    @Test fun ambiguousSignsHaveNoHost() {
        for (address in listOf("https://straße.example", "https://STRAẞE.example", "https://βόλος.example", "https://ΒΌΛΟς.example", "https://a\u200Db.example", "https://a\u200Cb.example")) assertNull(address, hostOf(address))
    }

    @Test fun theHostIsWhatABrowserWouldOpen() {
        assertEquals("evil.com", hostOf("https://bank.example@evil.com/"))
        assertEquals("evil.com", hostOf("https://evil.com/bank.example"))
        assertEquals("evil.com", hostOf("https://evil.com?bank.example"))
        // Browsers read the backslash as a slash, others do not.
        assertNull(hostOf("https://evil.com\\@bank.example"))
    }

    @Test fun anythingElseHasNoHost() {
        for (text in listOf("", " ", "my bank", "javascript:alert(1)", "androidapp://com.bank", "https://", "https://.", "file:///x", "https://a b.example")) assertNull(text, hostOf(text))
    }

    @Test fun sameHostAndSubdomainsMatch() {
        assertTrue(hostMatches("bank.example", "bank.example"))
        assertTrue(hostMatches("bank.example", "login.bank.example"))
        assertTrue(hostMatches("localhost", "localhost"))
    }

    /** Anyone can get a page below these, so such a page is somebody else. */
    @Test fun belowASharedAddressOnlyTheSameHostMatches() {
        for (shared in listOf("github.io", "blogspot.com", "co.uk", "vercel.app", "foo.kobe.jp")) {
            assertTrue(shared, hostMatches(shared, shared))
            assertFalse(shared, hostMatches(shared, "evil.$shared"))
            assertTrue(shared, hostMatches("me.$shared", "login.me.$shared"))
        }
        // An exception in the list.
        assertTrue(hostMatches("city.kobe.jp", "login.city.kobe.jp"))
    }

    @Test fun nothingElseMatches() {
        assertFalse(hostMatches("bank.example", "bank.example.evil.com"))
        assertFalse(hostMatches("bank.example", "evilbank.example"))
        assertFalse(hostMatches("login.bank.example", "bank.example"))
        assertFalse(hostMatches("example", "bank.example"))
        assertFalse(hostMatches("0.0.1", "192.0.0.1"))
        assertFalse(hostMatches("1.1", "10.0.1.1"))
    }
}
