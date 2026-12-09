package com.familyguard.child

import com.familyguard.child.router.RouterPageMap
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterPageMapTest {
    private val loginPage = """
        <html><head><title>H188A</title><script src="/js/util.js?v=3"></script><link href="css/main.css"></head>
        <body><form name="f" action="/boafrm/formLoginSetup?token=abc123" method="POST">
          <input type="text" name="username" value="admin">
          <input type="password" name="password" value="MySecretPass">
          <input type="hidden" name="csrf_token" value="TOKEN-XYZ">
          <select name="lang"><option value="ar" selected>عربي</option></select>
          <input type="submit" value="Login">
        </form>
        <a href="http://192.168.1.1/help.html">help</a><a href="https://www.zte.com.cn/">zte</a>
        <script>var page = "/getpage.lua"; location.href='javascript:void(0)';</script></body></html>
    """.trimIndent()

    @Test
    fun keepsTheShapeOfTheLoginForm() {
        val map = RouterPageMap.of(loginPage, "http://192.168.1.1/index.asp")
        val form = map.forms.single()
        assertEquals("/boafrm/formLoginSetup", form.action)
        assertEquals("post", form.method)
        assertEquals(
            listOf("username" to "text", "password" to "password", "csrf_token" to "hidden", "lang" to "select"),
            form.fields.filter { it.type != "submit" }.map { it.name to it.type },
        )
        assertTrue("/index.asp" in map.paths)
        assertTrue("/js/util.js" in map.paths)
        assertTrue("/css/main.css" in map.paths)
        assertTrue("/help.html" in map.paths)
        assertTrue("/getpage.lua" in map.paths)
    }

    @Test
    fun neverCarriesValuesTokensOrOutsideAddresses() {
        val json = Json.encodeToString(RouterPageMap.serializer(), RouterPageMap.of(loginPage, "http://192.168.1.1/"))
        listOf("MySecretPass", "TOKEN-XYZ", "abc123", "admin\"", "zte.com", "javascript", "عربي").forEach { secret ->
            assertFalse("leaked $secret", json.contains(secret))
        }
    }

    @Test
    fun cleanPathDropsQueriesAndForeignHosts() {
        assertEquals("/a/b.cgi", RouterPageMap.cleanPath("/a/b.cgi?sid=123"))
        assertEquals("/x.htm", RouterPageMap.cleanPath("x.htm"))
        assertEquals("/", RouterPageMap.cleanPath("http://192.168.0.1"))
        assertNull(RouterPageMap.cleanPath("https://evil.example/x"))
        assertNull(RouterPageMap.cleanPath("javascript:alert(1)"))
        assertNull(RouterPageMap.cleanPath("/a b<c>"))
    }
}
