package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.server.api.auth.ApiAuth
import dev.magnusv.venuslocal.server.api.auth.sessionRoutes
import dev.magnusv.venuslocal.server.hub.api.installApi
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AuthTest {
    private val dir = Files.createTempDirectory("auth")
    private val sessions = dir.resolve("sessions.txt")
    private val passwordFile = dir.resolve("web-password")

    private fun app(auth: ApiAuth, block: suspend io.ktor.server.testing.ApplicationTestBuilder.() -> Unit) = testApplication {
        application {
            installApi(auth)
            routing {
                sessionRoutes(auth)
                get("/api/v2/devices") { call.respondText("[]") }
                put("/api/v2/devices/x/mode") { call.respondText("{\"ok\":true}") }
            }
        }
        block()
    }

    @Test fun `a browser signs in with the password and uses a session`() = app(ApiAuth("token", "browser-pass", sessions)) {
        val browser = createClient { install(HttpCookies) }
        assertEquals("""{"required":true,"signedIn":false,"canSetPassword":false,"passwordSet":true,"passwordLocked":true}""", browser.get("/api/v2/session").bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, browser.get("/api/v2/devices").status)
        val signIn = browser.post("/api/v2/session") { contentType(ContentType.Application.Json); setBody("""{"secret":"browser-pass"}""") }
        assertEquals(HttpStatusCode.OK, signIn.status)
        assertTrue(signIn.headers["Set-Cookie"]!!.let { it.contains("HttpOnly") && it.contains("SameSite=Strict") })
        assertEquals(HttpStatusCode.OK, browser.get("/api/v2/devices").status)
        // A change from a browser needs the header another site can't send without asking first.
        assertEquals(HttpStatusCode.Forbidden, browser.put("/api/v2/devices/x/mode").status)
        assertEquals(HttpStatusCode.OK, browser.put("/api/v2/devices/x/mode") { header(ApiAuth.CSRF_HEADER, "venus") }.status)
        // Programs keep using the token.
        assertEquals(HttpStatusCode.OK, client.put("/api/v2/devices/x/mode") { header("Authorization", "Bearer token") }.status)
        assertEquals(HttpStatusCode.NoContent, browser.delete("/api/v2/session").status)
        assertEquals(HttpStatusCode.Unauthorized, browser.get("/api/v2/devices").status)
    }

    @Test fun `sessions survive a restart, only as hashes`() {
        val first = ApiAuth("token", null, sessions)
        val session = (first.signIn("token") as ApiAuth.SignIn.Ok).session
        assertTrue(!Files.readString(sessions).contains(session))
        assertTrue(ApiAuth("token", null, sessions).sessionOk(session))
    }

    @Test fun `without a token or password the API stays open`() = app(ApiAuth(null, null, sessions)) {
        assertEquals("""{"required":false,"signedIn":true,"canSetPassword":true,"passwordSet":false,"passwordLocked":false}""", client.get("/api/v2/session").bodyAsText())
        assertEquals(HttpStatusCode.OK, client.put("/api/v2/devices/x/mode").status)
    }

    @Test fun `the first visitor chooses the password once, and it applies at once`() = app(ApiAuth(null, null, sessions, passwordFile)) {
        val browser = createClient { install(HttpCookies) }
        fun body(p: String) = """{"password":"$p"}"""
        // Without the header another site can't add, nothing happens.
        assertEquals(HttpStatusCode.Forbidden, browser.post("/api/v2/session/password") { contentType(ContentType.Application.Json); setBody(body("long enough")) }.status)
        assertEquals(HttpStatusCode.BadRequest, browser.post("/api/v2/session/password") {
            header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody(body("short"))
        }.status)
        val set = browser.post("/api/v2/session/password") { header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody(body("long enough")) }
        assertEquals(HttpStatusCode.OK, set.status)
        // That browser is in; everyone else now has to sign in.
        assertEquals(HttpStatusCode.OK, browser.get("/api/v2/devices").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v2/devices").status)
        assertEquals("""{"required":true,"signedIn":false,"canSetPassword":false,"passwordSet":true,"passwordLocked":false}""", client.get("/api/v2/session").bodyAsText())
        assertEquals(HttpStatusCode.Conflict, client.post("/api/v2/session/password") {
            header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody(body("someone else"))
        }.status)
        // Kept as a hash only, and it survives a restart.
        assertTrue(!Files.readString(passwordFile).contains("long enough"))
        assertTrue(ApiAuth(null, null, sessions, passwordFile).signIn("long enough") is ApiAuth.SignIn.Ok)
    }

    @Test fun `with a token but no password yet, the password can still be chosen once`() = app(ApiAuth("token", null, sessions, passwordFile)) {
        val browser = createClient { install(HttpCookies) }
        assertEquals("""{"required":true,"signedIn":false,"canSetPassword":true,"passwordSet":false,"passwordLocked":false}""", browser.get("/api/v2/session").bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, browser.get("/api/v2/devices").status)
        val set = browser.post("/api/v2/session/password") { header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody("""{"password":"long enough"}""") }
        assertEquals(HttpStatusCode.OK, set.status)
        assertEquals(HttpStatusCode.OK, browser.get("/api/v2/devices").status)
        assertEquals("""{"required":true,"signedIn":false,"canSetPassword":false,"passwordSet":true,"passwordLocked":false}""", client.get("/api/v2/session").bodyAsText())
        assertEquals(HttpStatusCode.OK, client.get("/api/v2/devices") { header("Authorization", "Bearer token") }.status)
    }

        @Test fun `WEB_PASSWORD is stored as a hash and keeps working after it is removed`() {
        assertTrue(ApiAuth(null, "from env", sessions, passwordFile).required)
        assertTrue(!Files.readString(passwordFile).contains("from env"))
        val later = ApiAuth(null, null, sessions, passwordFile)
        assertTrue(later.required)
        assertTrue(later.signIn("from env") is ApiAuth.SignIn.Ok)
        // A new WEB_PASSWORD replaces the stored one (the way back in when it's forgotten).
        ApiAuth(null, "new from env", sessions, passwordFile)
        assertEquals(ApiAuth.SignIn.Wrong, ApiAuth(null, null, sessions, passwordFile).signIn("from env"))
        assertTrue(ApiAuth(null, null, sessions, passwordFile).signIn("new from env") is ApiAuth.SignIn.Ok)
        assertEquals(ApiAuth.SetPassword.NotAllowed, later.setPassword("anything long"))
    }

    @Test fun `a password file that can't be read stops the start instead of opening the API`() {
        val unreadable = Files.createDirectories(dir.resolve("unreadable"))
        assertTrue(runCatching { ApiAuth(null, null, sessions, unreadable) }.isFailure)
    }

    @Test fun `the stored hash is private`() {
        ApiAuth(null, "from env", sessions, passwordFile)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(passwordFile)))
    }

    @Test fun `the signed-in user changes the password and other browsers are signed out`() = app(ApiAuth(null, null, sessions, passwordFile)) {
        val browser = createClient { install(HttpCookies) }
        val other = createClient { install(HttpCookies) }
        fun json(body: String): io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody(body)
        }
        browser.post("/api/v2/session/password", json("""{"password":"first password"}"""))
        other.post("/api/v2/session", json("""{"secret":"first password"}"""))
        assertEquals(HttpStatusCode.OK, other.get("/api/v2/devices").status)
        // Signed in, but without the header another site can't send: refused.
        assertEquals(HttpStatusCode.Forbidden, browser.put("/api/v2/session/password") {
            contentType(ContentType.Application.Json); setBody("""{"current":"first password","password":"second password"}""")
        }.status)
        // Not signed in: not even asked.
        assertEquals(HttpStatusCode.Unauthorized, client.put("/api/v2/session/password", json("""{"current":"first password","password":"second password"}""")).status)
        assertEquals(HttpStatusCode.Unauthorized, browser.put("/api/v2/session/password", json("""{"current":"wrong one","password":"second password"}""")).status)
        assertEquals(HttpStatusCode.BadRequest, browser.put("/api/v2/session/password", json("""{"current":"first password","password":"short"}""")).status)
        val changed = browser.put("/api/v2/session/password", json("""{"current":"first password","password":"second password"}"""))
        assertEquals(HttpStatusCode.OK, changed.status)
        assertEquals(HttpStatusCode.OK, browser.get("/api/v2/devices").status)
        assertEquals(HttpStatusCode.Unauthorized, other.get("/api/v2/devices").status)
        val restarted = ApiAuth(null, null, sessions, passwordFile)
        assertEquals(ApiAuth.SignIn.Wrong, restarted.signIn("first password"))
        assertTrue(restarted.signIn("second password") is ApiAuth.SignIn.Ok)
    }

    @Test fun `WEB_PASSWORD can't be changed in the page while it is set`() {
        val auth = ApiAuth(null, "from env", sessions, passwordFile)
        assertTrue(auth.passwordSet && auth.passwordLocked)
        assertEquals(ApiAuth.ChangePassword.NotAllowed, auth.changePassword("from env", "something new"))
        // Once the line is gone the stored password can be changed.
        val later = ApiAuth(null, null, sessions, passwordFile)
        assertTrue(later.passwordSet && !later.passwordLocked)
        assertTrue(later.changePassword("from env", "something new") is ApiAuth.ChangePassword.Ok)
    }

    @Test fun `the change route refuses WEB_PASSWORD`() = app(ApiAuth(null, "from env", sessions, passwordFile)) {
        val browser = createClient { install(HttpCookies) }
        fun json(body: String): io.ktor.client.request.HttpRequestBuilder.() -> Unit = {
            header(ApiAuth.CSRF_HEADER, "venus"); contentType(ContentType.Application.Json); setBody(body)
        }
        browser.post("/api/v2/session", json("""{"secret":"from env"}"""))
        assertEquals(HttpStatusCode.Conflict, browser.put("/api/v2/session/password", json("""{"current":"from env","password":"something new"}""")).status)
    }


    @Test fun `wrong passwords never lock anyone out`() {
        val auth = ApiAuth(null, "the password", sessions)
        repeat(20) { assertEquals(ApiAuth.SignIn.Wrong, auth.signIn("typo")) }
        assertTrue(auth.signIn("the password") is ApiAuth.SignIn.Ok)
    }

    @Test fun `the app may send the web password where it sends the token, and a changed password stops it`() {
        val auth = ApiAuth(null, null, sessions, passwordFile)
        auth.setPassword("first password")
        assertTrue(auth.bearerOk("Bearer first password"))
        assertTrue(auth.bearerOk("Bearer first password")) // remembered
        assertTrue(!auth.bearerOk("Bearer wrong"))
        assertTrue(!auth.bearerOk("first password"))
        auth.changePassword("first password", "second password")
        assertTrue(!auth.bearerOk("Bearer first password"))
        assertTrue(auth.bearerOk("Bearer second password"))
        // The token still works as before.
        assertTrue(ApiAuth("tok", null, sessions).bearerOk("Bearer tok"))
    }
}
