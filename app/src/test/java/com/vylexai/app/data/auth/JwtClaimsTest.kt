package com.vylexai.app.data.auth

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JwtClaimsTest {
    private fun jwt(payload: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("""{"alg":"HS256"}""".toByteArray()) + "." +
            enc.encodeToString(payload.toByteArray()) + ".sig"
    }

    @Test fun `reads the sub claim`() {
        val token = jwt("""{"sub":"6f1c2b9e-1111-4c4c-9a9a-000000000001","exp":1}""")
        assertEquals("6f1c2b9e-1111-4c4c-9a9a-000000000001", JwtClaims.subject(token))
    }

    @Test fun `garbage and missing tokens have no subject`() {
        assertNull(JwtClaims.subject(null))
        assertNull(JwtClaims.subject("not-a-jwt"))
        assertNull(JwtClaims.subject("a.%%%.c"))
        assertNull(JwtClaims.subject(jwt("""{"exp":1}""")))
    }
}
