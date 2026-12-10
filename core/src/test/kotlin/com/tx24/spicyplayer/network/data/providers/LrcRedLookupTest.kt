package com.tx24.spicyplayer.network.data.providers

import com.google.gson.Gson
import com.tx24.spicyplayer.network.data.LyricsLookupRequest
import com.tx24.spicyplayer.network.data.ProviderResult
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class LrcRedLookupTest {
    @Test fun lookupUsesTheNextCursorWhenTheFirstRecordingHasNoLyrics() = runBlocking {
        val visited = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            visited.add(url.encodedPath)
            val body = when (url.encodedPath) {
                "/search.json" -> {
                    if (url.queryParameter("after") == null) {
                        """{"hits":[${hit("GBAYE9200070")}],"next":"p24"}"""
                    } else {
                        assertEquals("p24", url.queryParameter("after"))
                        """{"hits":[${hit("USLF29400135")}]}"""
                    }
                }
                "/s/GBAYE9200070.song.json" -> "{}"
                "/s/USLF29400135.song.json" -> """{"source":"<tt/>"}"""
                else -> error("Unexpected URL: $url")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val provider = LrcRedLyricsProvider(client, Gson())
        val result = provider.fetch(LyricsLookupRequest("Artist", "Song", "Album", 200)) as ProviderResult.Hit

        assertEquals(listOf("/search.json", "/s/GBAYE9200070.song.json", "/search.json", "/s/USLF29400135.song.json"), visited)
        assertEquals("<tt/>", result.payload.ttmlLyrics)
        assertEquals("https://lrc.red/", result.payload.attribution?.providerUrl)
    }

    private fun hit(isrc: String) =
        """{"isrc":"$isrc","title":"Song","artist":"Artist","album":"Album","duration":200}"""
}
