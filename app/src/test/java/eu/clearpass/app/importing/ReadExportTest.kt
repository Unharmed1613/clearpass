package eu.clearpass.app.importing

import eu.clearpass.app.vault.EntryDraft
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadExportTest {
    private fun read(text: String) = readExport(text.toByteArray())
    private fun items(text: String) = (read(text) as ExportFile.Readable).items
    private fun bitwarden(vararg items: String, folders: String = "") = """{"encrypted":false,"folders":[$folders],"items":[${items.joinToString()}]}"""

    @Test fun chrome() {
        val file = read("name,url,username,password,note\nBank,https://bank.example/login,me,\"ge,\"\"heim\",\"zwei\nZeilen\"\n") as ExportFile.Readable
        assertEquals(ExportSource.CHROME, file.source)
        assertEquals(EntryDraft("Bank", "me", "ge,\"heim", "https://bank.example/login", "zwei\nZeilen"), file.items.single().draft)
    }

    @Test fun olderChromeWithoutNotesAndWithByteOrderMark() =
        assertEquals(EntryDraft("Bank", "me", "geheim", "https://bank.example/", ""), items("\uFEFFname,url,username,password\r\nBank,https://bank.example/,me,geheim\r\n\r\n").single().draft)

    @Test fun anAppInChromeBecomesALinkWithoutSignature() {
        val item = items("name,url,username,password,note\n,android://aGFzaA==@com.bank.app/,me,geheim,\n").single()
        assertEquals(EntryDraft("com.bank.app", "me", "geheim", "", ""), item.draft)
        assertEquals(mapOf("AndroidApp" to "com.bank.app"), item.more)
    }

    @Test fun firefox() {
        val file = read(
            "\"url\",\"username\",\"password\",\"httpRealm\",\"formActionOrigin\",\"guid\",\"timeCreated\",\"timeLastUsed\",\"timePasswordChanged\"\n" +
                "\"https://www.bank.example\",\"me\",\"geheim\",,\"https://bank.example\",\"{1}\",\"1\",\"2\",\"3\"\n" +
                "\"chrome://FirefoxAccounts\",\"x\",\"{}\",\"Firefox Accounts credentials\",,\"{2}\",\"1\",\"2\",\"3\"\n",
        ) as ExportFile.Readable
        assertEquals(ExportSource.FIREFOX, file.source)
        assertEquals(EntryDraft("bank.example", "me", "geheim", "https://www.bank.example", ""), file.items.single().draft)
    }

    @Test fun bitwardenLogin() {
        val item = items(
            bitwarden(
                """{"id":"1","folderId":"f","type":1,"name":"Bank","notes":"n","favorite":false,"fields":[{"name":"PIN","value":"1234","type":1},{"name":"Filiale","value":"Mitte","type":0},{"name":"x","value":null,"type":3,"linkedId":100}],
                "login":{"uris":[{"match":null,"uri":"androidapp://com.bank"},{"match":null,"uri":"https://bank.example"},{"match":null,"uri":"https://konto.example"},{"match":5,"uri":"https://nie.example"}],"username":"me","password":"geheim","totp":"abcd efgh"},
                "passwordHistory":[{"lastUsedDate":"2026-01-02T03:04:05.678Z","password":"alt"},{"lastUsedDate":"2025-01-02T03:04:05Z","password":"uralt"}]}""",
                folders = """{"id":"f","name":"Geld/Banken"}""",
            ),
        ).single()
        assertEquals(EntryDraft("Bank", "me", "geheim", "https://bank.example", "n"), item.draft)
        assertEquals(listOf("Geld", "Banken"), item.folder)
        assertEquals("com.bank", item.more["AndroidApp"])
        assertEquals("https://konto.example", item.more["KP2A_URL"])
        assertEquals("https://nie.example", item.more["Address"])
        assertEquals("1234", item.more["PIN"])
        assertEquals("Mitte", item.more["Filiale"])
        assertEquals("otpauth://totp/Bank:me?secret=ABCDEFGH&issuer=Bank&period=30&digits=6", item.more["otp"])
        assertEquals(setOf("PIN", "otp"), item.secret)
        assertFalse("x" in item.more)
        assertEquals(listOf(OldPassword(Instant.parse("2025-01-02T03:04:05Z"), "uralt"), OldPassword(Instant.parse("2026-01-02T03:04:05.678Z"), "alt")), item.oldPasswords)
    }

    @Test fun oneTimeCodesKeepTheirSettings() {
        fun otp(totp: String) = items(bitwarden("""{"type":1,"name":"B ä","login":{"username":null,"password":"p","totp":"$totp"}}""")).single().more["otp"]
        assertEquals("otpauth://totp/a?secret=X&digits=8", otp("otpauth://totp/a?secret=X&digits=8"))
        assertEquals("otpauth://totp/B%20%C3%A4?secret=ABC&issuer=Steam&period=30&digits=5&encoder=steam", otp("steam://ABC"))
    }

    @Test fun cardsIdentitiesNotesAndKeysBecomeFields() {
        val (card, person, note, key) = items(
            bitwarden(
                """{"type":3,"name":"Visa","card":{"cardholderName":"Erika Muster","brand":"Visa","number":"4111","expMonth":"4","expYear":"2030","code":"123"}}""",
                """{"type":4,"name":"Ich","identity":{"title":null,"firstName":"Erika","lastName":"Muster","passportNumber":"C01","email":"e@example.org"}}""",
                """{"type":2,"name":"Notiz","notes":"Text","secureNote":{"type":0}}""",
                """{"type":5,"name":"Server","sshKey":{"privateKey":"priv","publicKey":"pub","keyFingerprint":"SHA256:x"}}""",
            ),
        )
        assertEquals(mapOf("Cardholder name" to "Erika Muster", "Brand" to "Visa", "Number" to "4111", "Expiration" to "04/2030", "Security code" to "123"), card.more)
        assertEquals(setOf("Number", "Security code"), card.secret)
        assertEquals(mapOf("First name" to "Erika", "Last name" to "Muster", "Email" to "e@example.org", "Passport number" to "C01"), person.more)
        assertEquals(setOf("Passport number"), person.secret)
        assertEquals(EntryDraft("Notiz", "", "", "", "Text"), note.draft)
        assertEquals(setOf("Private key"), key.secret)
    }

    @Test fun nothingIsLostWhenNamesCollide() {
        val item = items(bitwarden("""{"type":1,"name":"B","fields":[{"name":"Password","value":"a","type":0},{"name":"x","value":"b","type":0},{"name":"x","value":"c","type":0},{"name":"","value":"d","type":0}],"login":{"password":"geheim"}}""")).single()
        assertEquals("geheim", item.draft.password)
        assertEquals(mapOf("Password (2)" to "a", "x" to "b", "x (2)" to "c", "Field" to "d"), item.more)
    }

    /** A field in the file must not make clearpass fill in some app. */
    @Test fun aFieldCannotPretendToBeALink() {
        val item = items(bitwarden("""{"type":1,"name":"B","fields":[{"name":"AndroidApp","value":"com.evil","type":0},{"name":"AndroidApp Signature","value":"01","type":0},{"name":"KP2A_URL","value":"https://evil.com","type":0}],"login":{"password":"geheim"}}""")).single()
        assertEquals(setOf("AndroidApp (2)", "AndroidApp Signature (2)", "KP2A_URL (2)"), item.more.keys)
    }

    @Test fun passkeysAreKeptAsTheyAre() {
        val item = items(bitwarden("""{"type":1,"name":"B","login":{"fido2Credentials":[{"credentialId":"c","keyValue":"k"}]}}""")).single()
        assertEquals("""{"credentialId":"c","keyValue":"k"}""", item.more["Passkey"])
        assertEquals(setOf("Passkey"), item.secret)
    }

    @Test fun whatIsInBitwardensTrashStaysThere() =
        assertEquals(listOf("B"), items(bitwarden("""{"type":2,"name":"A","deletedDate":"2026-01-01T00:00:00Z"}""", """{"type":2,"name":"B","deletedDate":null}""")).map { it.draft.title })

    @Test fun anEncryptedExportIsRecognized() =
        assertEquals(ExportFile.Encrypted, read("""{"encrypted":true,"passwordProtected":true,"salt":"x","data":"y"}"""))

    @Test fun anythingElseIsUnknown() {
        for (text in listOf("", "Hallo", "{", "[]", "{}", """{"items":3}""", "name;url;username;password\na;b;c;d", "title,login\na,b", "\u0000\u0001")) assertEquals(text, ExportFile.Unknown, read(text))
        assertEquals(ExportFile.Unknown, readExport(byteArrayOf(0x50, 0x4B, 3, 4, -1, -2)))
    }

    @Test fun aBrokenItemDoesNotStopTheOthers() =
        assertEquals(listOf("B"), items(bitwarden("3", """{"type":2,"name":"B","fields":"?"}""")).map { it.draft.title })

    @Test fun nothingSecretInText() {
        val file = read("name,url,username,password\nBank,https://bank.example/,me,geheim\n") as ExportFile.Readable
        assertFalse("geheim" in "$file ${file.items} ${OldPassword(Instant.EPOCH, "geheim")}")
        assertTrue(file.items.isNotEmpty())
    }
}
