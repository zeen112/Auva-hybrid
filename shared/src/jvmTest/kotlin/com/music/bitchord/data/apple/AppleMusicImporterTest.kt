package com.music.bitchord.data.apple

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppleMusicImporterTest {

    @Test
    fun playlistLinksParseStorefrontAndId() {
        val editorial = "pl.f4d106fed2bd41149aaacabb233eb5eb"
        assertEquals(
            ApplePlaylistRef("us", editorial),
            AppleMusicImporter.extractPlaylist(
                "https://music.apple.com/us/playlist/todays-hits/$editorial",
            ),
        )
        // A user's own shared playlist, from another storefront, with the
        // tracking query the share sheet appends.
        assertEquals(
            ApplePlaylistRef("id", "pl.u-abc123XYZ"),
            AppleMusicImporter.extractPlaylist(
                "  https://music.apple.com/id/playlist/punya-teman/pl.u-abc123XYZ?ls=1  ",
            ),
        )
        // No slug, no storefront, no scheme: still the same playlist.
        assertEquals(
            ApplePlaylistRef("us", editorial),
            AppleMusicImporter.extractPlaylist("https://music.apple.com/playlist/$editorial"),
        )
        assertEquals(
            ApplePlaylistRef("gb", editorial),
            AppleMusicImporter.extractPlaylist("music.apple.com/gb/playlist/hits/$editorial"),
        )
    }

    @Test
    fun nonPlaylistLinksAreRefused() {
        assertNull(
            AppleMusicImporter.extractPlaylist(
                "https://music.apple.com/us/album/housewife-single/1234567890",
            ),
        )
        assertNull(
            AppleMusicImporter.extractPlaylist(
                "https://music.apple.com/us/song/housewife/1234567890",
            ),
        )
        assertNull(
            AppleMusicImporter.extractPlaylist(
                "https://notapple.com/us/playlist/hits/pl.f4d106fed2bd41149aaacabb233eb5eb",
            ),
        )
        assertNull(
            AppleMusicImporter.extractPlaylist(
                "ftp://music.apple.com/us/playlist/hits/pl.f4d106fed2bd41149aaacabb233eb5eb",
            ),
        )
        assertNull(AppleMusicImporter.extractPlaylist("https://music.apple.com/us/playlist/hits"))
        assertNull(AppleMusicImporter.extractPlaylist(""))
    }

    @Test
    fun playlistPageReadsNameTracksAndNext() {
        val page = AppleMusicImporter.parsePlaylistPage(
            """
            {"data":[{"id":"pl.x","type":"playlists",
              "attributes":{"name":"Punya Teman"},
              "relationships":{"tracks":{
                "next":"/v1/catalog/id/playlists/pl.x/tracks?offset=2",
                "data":[
                  {"id":"1","type":"songs","attributes":{
                    "name":"Housewife","artistName":"Tate McRae",
                    "albumName":"Housewife - Single","durationInMillis":208810}},
                  {"id":"2","type":"songs","attributes":{
                    "name":"Stop The Wedding!","artistName":"Ashe",
                    "albumName":"Stop The Wedding! - Single","durationInMillis":198840}}
                ]}}}]}
            """.trimIndent(),
        )
        assertEquals("Punya Teman", page.name)
        assertEquals("/v1/catalog/id/playlists/pl.x/tracks?offset=2", page.next)
        assertEquals(2, page.tracks.size)
        assertEquals("Housewife", page.tracks[0].title)
        assertEquals("Tate McRae", page.tracks[0].artist)
        assertEquals("Housewife - Single", page.tracks[0].album)
        assertEquals(208810L, page.tracks[0].durationMs)
    }

    @Test
    fun trackPageReadsBareSongList() {
        val page = AppleMusicImporter.parsePlaylistPage(
            """
            {"next":"/v1/catalog/id/playlists/pl.x/tracks?offset=4",
             "data":[
               {"id":"3","type":"songs","attributes":{
                 "name":"Lagu Ketiga","artistName":"Penyanyi","durationInMillis":180000}}
             ]}
            """.trimIndent(),
        )
        assertNull(page.name)
        assertEquals("/v1/catalog/id/playlists/pl.x/tracks?offset=4", page.next)
        assertEquals("Lagu Ketiga", page.tracks.single().title)
        assertEquals(180000L, page.tracks.single().durationMs)
    }
}
