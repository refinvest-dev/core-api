package com.refinvest.core.tradingreview.adapter.web.ownerquery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import org.springframework.mock.web.MockHttpServletRequest

class BookListQueryParserTest {
    private fun parse(raw:String)=BookListQueryParser.parse(MockHttpServletRequest("GET","/trading-accounts/9223372036854775806/books").apply{queryString=raw})

    @Test fun `canonical paging defaults and decoded aliases retain their meaning`() {
        for((raw,page,size)in listOf(Triple("",0,20),Triple("page=0",0,20),Triple("size=1",0,1),
            Triple("page=2147483647&size=100",Int.MAX_VALUE,100),Triple("%70age=%31&%73ize=%32%30",1,20))) {
            assertEquals(page,parse(raw).page);assertEquals(size,parse(raw).size)
        }
    }

    @Test fun `malformed percent UTF8 duplicates field shape and lexical numbers are not repaired`() {
        for(raw in listOf("page=","size=","page","page=-1","page=-0","page=+1","page=01","page=1.0","page=1e0",
            "page=2147483648","size=101","size=0","size=020","page=%201","page=1%20","page=%EF%BC%91",
            "page=1&page=1","page=0&%70age=0","ownerId=1","Page=0","page=%","page=%GG","page=%FF","%FF=1",
            "page=%2531","%７０age=1","page=%３１","page=1;size=2","page=1&&size=20","&page=1","page=1&","=1")) assertFails(raw){parse(raw)}
    }

    @Test
    fun `parent is decoded exactly once before canonical int64 validation`() {
        val encoded = MockHttpServletRequest("GET", "/trading-accounts/%39%32%32%33%33%37%32%30%33%36%38%35%34%37%37%35%38%30%37/books")
        assertEquals(Long.MAX_VALUE, BookListQueryParser.parse(encoded).accountId)

        val contextual = MockHttpServletRequest("GET", "/core/trading-accounts/%31/books").apply {
            contextPath = "/core"
        }
        assertEquals(1, BookListQueryParser.parse(contextual).accountId)

        for (parent in listOf("", "0", "01", "-0", "-1", "+1", "%2B1", "1.0", "1e0", "%2531",
            "%31%2F", "1/2", "%FF", "%C0%B1", "9223372036854775808", "%EF%BC%91", "%31%20")) {
            assertFails(parent) {
                BookListQueryParser.parse(MockHttpServletRequest("GET", "/trading-accounts/$parent/books"))
            }
        }
        for (path in listOf("/trading-accounts/1/books/", "/trading-accounts/1/books/other", "/other/1/books")) {
            assertFails(path) { BookListQueryParser.parse(MockHttpServletRequest("GET", path)) }
        }
    }

}
