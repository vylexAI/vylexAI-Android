package com.vylexai.app.data.net

import com.vylexai.app.data.auth.AuthTokenStore
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Translates coordinator HTTP status codes into [VylexException]s.
 *
 * Runs as an application-level OkHttp interceptor so Retrofit suspend calls
 * receive typed exceptions instead of opaque HttpException objects.
 */
@Singleton
class ErrorMappingInterceptor @Inject constructor(
    private val tokenStore: AuthTokenStore
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = try {
            chain.proceed(chain.request())
        } catch (e: IOException) {
            throw VylexException.Unavailable(e)
        }

        if (response.isSuccessful) return response

        val bodyPreview = try {
            response.peekBody(MAX_ERROR_BODY_BYTES).string()
        } catch (_: IOException) {
            ""
        }

        when {
            response.code == HTTP_UNAUTHORIZED -> {
                // Only a rejected session token signs the user out (VYLEX-23). A 401 from
                // /auth/login means "wrong password", and a 401 for a request sent with an
                // older token must not wipe a newer login.
                val request = chain.request()
                val sentToken = request.header(HEADER_AUTHORIZATION)?.removePrefix(BEARER_PREFIX)
                if (!sentToken.isNullOrBlank() && !isAuthEndpoint(request)) {
                    tokenStore.expire(sentToken)
                }
                response.close()
                throw VylexException.AuthExpired()
            }
            response.code == HTTP_PAYMENT_REQUIRED -> {
                response.close()
                throw VylexException.InsufficientFunds()
            }
            response.code in CLIENT_ERRORS -> {
                response.close()
                throw VylexException.BadRequest(bodyPreview.ifBlank { "bad_request" })
            }
            response.code in SERVER_ERRORS -> {
                response.close()
                throw VylexException.Unavailable()
            }
        }
        return response
    }

    private fun isAuthEndpoint(request: Request): Boolean {
        val segments = request.url.pathSegments.filter { it.isNotEmpty() }
        return segments.size >= 2 && segments[segments.size - 2] == "auth"
    }

    private companion object {
        const val MAX_ERROR_BODY_BYTES = 4_096L
        const val HEADER_AUTHORIZATION = "Authorization"
        const val BEARER_PREFIX = "Bearer "

        // HTTP status codes (RFC 9110) given domain-meaningful names here so the
        // `when` branches read as intent, not magic numbers.
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_PAYMENT_REQUIRED = 402
        val CLIENT_ERRORS = setOf(400, 403, 404, 409, 422)
        val SERVER_ERRORS = 500..599
    }
}
