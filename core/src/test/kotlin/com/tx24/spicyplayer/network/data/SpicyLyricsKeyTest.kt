package com.tx24.spicyplayer.network.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SpicyLyricsKeyTest {
    @Test fun `public key works without per-user setup and invalid overrides fall back`() {
        assertEquals(SpicyLyricsKey.Check.Ok(SpicyLyricsKey.PUBLIC_KEY), SpicyLyricsKey.check(SpicyLyricsKey.PUBLIC_KEY))
        assertEquals(SpicyLyricsKey.PUBLIC_KEY, SpicyLyricsKey.resolve(""))
        assertEquals(SpicyLyricsKey.PUBLIC_KEY, SpicyLyricsKey.resolve("sl_sk_secret", "invalid"))
        assertEquals("sl_pk_environment", SpicyLyricsKey.resolve("", "sl_pk_environment"))
        assertEquals("sl_pk_personal", SpicyLyricsKey.resolve(" sl_pk_personal ", "sl_pk_environment"))
    }

    @Test
    fun `client keys pass trimmed, secret and junk keys don't`() {
        assertEquals(SpicyLyricsKey.Check.Ok("sl_pk_AbC123_-xyz"), SpicyLyricsKey.check("  sl_pk_AbC123_-xyz\n"))
        assertEquals(SpicyLyricsKey.Check.Empty, SpicyLyricsKey.check("   "))
        assertEquals(SpicyLyricsKey.Check.Secret, SpicyLyricsKey.check("sl_sk_AbC123xyz"))
        assertEquals(SpicyLyricsKey.Check.Invalid, SpicyLyricsKey.check("sl_pk_short"))
        assertEquals(SpicyLyricsKey.Check.Invalid, SpicyLyricsKey.check("sl_pk_AbC123xyz UMAMI=1"))
        assertEquals(SpicyLyricsKey.Check.Invalid, SpicyLyricsKey.check("hello"))
    }

    @Test
    fun `hint shows only the last four characters`() {
        assertEquals("sl_pk_…wxyz", SpicyLyricsKey.hint("sl_pk_abcdefghijklmnopqrstuvwxyz"))
    }
}
