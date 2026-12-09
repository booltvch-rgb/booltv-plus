package com.bool.iptv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlusUpdateLocationTest {
    private val repo = "booltvch-rgb/booltv-plus"
    private fun release(version: String, name: String, draft: Boolean = false, url: String? = null): JSONObject {
        val tag = "v$version-debug"
        return JSONObject().put("tag_name",tag).put("draft",draft).put("prerelease",true)
            .put("assets",JSONArray().put(JSONObject().put("name",name).put("state","uploaded").put("size",87497010)
                .put("browser_download_url",url ?: "https://github.com/$repo/releases/download/$tag/$name")))
    }
    @Test fun selectsNewerPlusPrereleaseOnly() {
        val a = JSONArray().put(release("1.5.9","booltv-plus-1.5.9-debug.apk",draft=true))
            .put(release("1.5.8","bool-iptv-1.5.8.apk"))
            .put(release("1.5.7","booltv-plus-1.5.7-debug.apk",url="https://other.invalid/file.apk"))
            .put(release("1.5.3","booltv-plus-1.5.3-debug.apk"))
            .put(release("1.5.10","booltv-plus-1.5.10-debug.apk"))
        assertEquals("1.5.10",Updates.selectRelease(a,"1.5.2",repo)?.version)
        assertNull(Updates.selectRelease(a,"1.5.10",repo))
        assertTrue(Updates.isNewer("1.5.10","1.5.9"))
    }
    @Test fun networkLocationRejectsIncompleteCoordinates() {
        val a = JSONObject().put("success",true).put("city","Ashdod").put("region","Southern District")
            .put("country_code","IL").put("latitude",31.8).put("longitude",34.65)
            .put("timezone",JSONObject().put("id","Asia/Jerusalem"))
        val p = Geo.networkPlace(a,"he")
        assertEquals("Ashdod",p.city)
        assertEquals("IL",p.cc)
        assertEquals("Asia/Jerusalem",p.tz)
        a.remove("latitude")
        assertTrue(runCatching { Geo.networkPlace(a,"he") }.isFailure)
    }
}
