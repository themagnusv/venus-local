package dev.magnusv.venuslocal.server.api.auth

import dev.magnusv.venuslocal.core.hubapi.ChangePasswordDto
import dev.magnusv.venuslocal.core.hubapi.ErrorDto
import dev.magnusv.venuslocal.core.hubapi.SessionDto
import dev.magnusv.venuslocal.core.hubapi.SetPasswordDto
import dev.magnusv.venuslocal.core.hubapi.SignInDto
import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

/**
 * Signing a browser in and out:
 * - `GET /api/v2/session`: whether signing in is needed, whether this browser is, and whether the
 *   password may still be chosen
 * - `POST /api/v2/session` `{"secret": "..."}`: the API token or the web password; sets the session cookie
 * - `POST /api/v2/session/password` `{"password": "..."}`: the first visitor chooses the web password
 *   while the API is open (once; needs the [ApiAuth.CSRF_HEADER] header); signs that browser in
 * - `PUT /api/v2/session/password` `{"current": "...", "password": "..."}`: changes the web password
 *   (signed in; not while `WEB_PASSWORD` sets it); every other session ends
 * - `DELETE /api/v2/session`: signs out
 */
fun Route.sessionRoutes(auth: ApiAuth) {
    get("/api/v2/session") {
        val signedIn = !auth.required || auth.sessionOk(call.request.cookies[ApiAuth.COOKIE])
        call.respond(SessionDto(auth.required, signedIn, auth.canSetPassword, auth.passwordSet, auth.passwordLocked))
    }
    post("/api/v2/session") {
        when (val result = auth.signIn(call.receive<SignInDto>().secret)) {
            is ApiAuth.SignIn.Ok -> {
                call.setSession(result.session)
                call.respond(SessionDto(required = auth.required, signedIn = true))
            }
            ApiAuth.SignIn.Wrong -> call.respond(HttpStatusCode.Unauthorized, ErrorDto("Wrong token or password"))
        }
    }
    post("/api/v2/session/password") {
        if (call.request.header(ApiAuth.CSRF_HEADER) == null) {
            return@post call.respond(HttpStatusCode.Forbidden, ErrorDto("Changes from a browser need the ${ApiAuth.CSRF_HEADER} header"))
        }
        when (val result = auth.setPassword(call.receive<SetPasswordDto>().password)) {
            is ApiAuth.SetPassword.Ok -> {
                call.setSession(result.session)
                call.respond(SessionDto(required = true, signedIn = true))
            }
            ApiAuth.SetPassword.TooShort -> call.respond(HttpStatusCode.BadRequest, ErrorDto("At least ${ApiAuth.MIN_PASSWORD} characters"))
            ApiAuth.SetPassword.NotAllowed -> call.respond(HttpStatusCode.Conflict, ErrorDto("A password is set already"))
        }
    }
    put("/api/v2/session/password") {
        val body = call.receive<ChangePasswordDto>()
        when (val result = auth.changePassword(body.current, body.password)) {
            is ApiAuth.ChangePassword.Ok -> {
                call.setSession(result.session)
                call.respond(SessionDto(auth.required, true, false, auth.passwordSet, auth.passwordLocked))
            }
            ApiAuth.ChangePassword.TooShort -> call.respond(HttpStatusCode.BadRequest, ErrorDto("At least ${ApiAuth.MIN_PASSWORD} characters"))
            ApiAuth.ChangePassword.Wrong -> call.respond(HttpStatusCode.Unauthorized, ErrorDto("Wrong password"))
            ApiAuth.ChangePassword.NotAllowed -> call.respond(HttpStatusCode.Conflict, ErrorDto("The password is set in .env, or there is none to change"))
        }
    }
    delete("/api/v2/session") {
        auth.signOut(call.request.cookies[ApiAuth.COOKIE])
        call.response.cookies.append(Cookie(ApiAuth.COOKIE, "", maxAge = 0, path = "/", httpOnly = true, extensions = mapOf("SameSite" to "Strict")))
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun ApplicationCall.setSession(session: String) = response.cookies.append(
    Cookie(
        ApiAuth.COOKIE, session, maxAge = ApiAuth.SESSION_LIFE.seconds.toInt(), path = "/", httpOnly = true,
        secure = request.origin.scheme == "https", extensions = mapOf("SameSite" to "Strict"),
    ),
)
