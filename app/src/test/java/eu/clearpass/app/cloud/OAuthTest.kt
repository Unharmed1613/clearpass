package eu.clearpass.app.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthTest {
    private var now = 1_000_000L
    private var answer = HttpResponse(200, """{"access_token":"a","refresh_token":"r","expires_in":3600}""".toByteArray())
    private var sent = ""
    private val config = CloudConfig("kid", "ksecret", "dkey", googleRegistered = true)
    private val oauth = OAuth(config, "eu.test", { sent = "${it.url} ${it.body!!.decodeToString()}"; answer }, { now })

    @Test fun theChallengeIsTheOneOfTheStandard() {
        // RFC 7636, appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test fun eachSignInHasItsOwnState() {
        val first = oauth.begin(CloudService.DROPBOX)
        assertNotEquals(first.state, oauth.begin(CloudService.DROPBOX).state)
        val page = oauth.pageFor(first)
        assertTrue(page.contains("redirect_uri=eu.test%3A%2F%2Foauth%2Fdropbox"))
        assertTrue(page.contains("state=${first.state}"))
        assertTrue(page.contains("code_challenge=${challengeOf(first.verifier)}"))
        assertFalse(page.contains(first.verifier))
    }

    @Test fun codesBecomeTokens() {
        val signIn = oauth.begin(CloudService.DROPBOX)
        val tokens = oauth.exchange(signIn, "c o+de")
        assertEquals("a", tokens.access)
        assertEquals("r", tokens.refresh)
        assertEquals(now + 3_540_000, tokens.expiresAt)
        assertTrue(sent.startsWith("https://api.dropboxapi.com/oauth2/token "))
        assertTrue(sent.contains("code=c%20o%2Bde"))
        assertTrue(sent.contains("code_verifier=${signIn.verifier}"))

        oauth.exchange(oauth.begin(CloudService.KOOFR), "x")
        assertTrue(sent.startsWith("https://app.koofr.net/oauth2/token "))
        assertTrue(sent.contains("client_secret=ksecret"))
        assertFalse(sent.contains("code_verifier"))
    }

    @Test fun aWithdrawnGrantIsToldFromAFailure() {
        answer = HttpResponse(400, """{"error":"invalid_grant"}""".toByteArray())
        assertThrows(SignInNeededException::class.java) { oauth.renew(CloudService.KOOFR, "r") }
        for (other in listOf(HttpResponse(400, "?".toByteArray()), HttpResponse(503, ByteArray(0)), HttpResponse(200, "[]".toByteArray()))) {
            answer = other
            assertThrows(CloudException::class.java) { oauth.renew(CloudService.KOOFR, "r") }
        }
    }

    @Test fun aSignInWaitsTenMinutes() {
        val signIn = oauth.begin(CloudService.KOOFR)
        now += OAuth.SIGN_IN_MILLIS
        assertTrue(oauth.isFresh(signIn))
        now += 1
        assertFalse(oauth.isFresh(signIn))
        now = signIn.startedAt - 1
        assertFalse(oauth.isFresh(signIn))
    }

    @Test fun onlyRegisteredServicesAreOffered() {
        assertEquals(emptyList<CloudService>(), CloudConfig().services)
        assertEquals(CloudService.entries, config.services)
        assertEquals(listOf(CloudService.DROPBOX), CloudConfig(koofrClientId = "x", dropboxAppKey = "y").services)
    }

    @Test fun theTransportLeadsNowhereElse() {
        for (url in listOf(
            "https://example.org/", "http://app.koofr.net/", "https://app.koofr.net:444/",
            "https://app.koofr.net@example.org/", "https://app.koofr.net.example.org/",
        )) {
            assertThrows(url, IllegalArgumentException::class.java) { HttpsTransport.send(HttpRequest("GET", url)) }
        }
    }
}
