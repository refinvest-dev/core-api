package com.refinvest.core.tradingreview.adapter.web.ownerquery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import org.springframework.mock.web.MockHttpServletRequest

class AccountListQueryParserTest {
    private fun parse(raw:String)=AccountListQueryParser.parse(MockHttpServletRequest("GET","/trading-accounts").apply{queryString=raw})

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
}
