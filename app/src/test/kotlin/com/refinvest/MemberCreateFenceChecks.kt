package com.refinvest

import com.refinvest.core.auth.adapter.out.persistence.JdbcMemberAuthorityControlStore
import com.refinvest.core.shared.kernel.member.MemberId
import java.sql.Connection
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate

internal enum class MemberCreateFenceChecks(private val contract: String, private val routine: String) {
    BOOK("book-create", "lock_trading_book_create_member"),
    IMPORT("import-create", "lock_trading_import_create_member"),
    UPLOAD("import-artifact-upload", "lock_trading_import_upload_member");

    fun verifyCommitOrders(source: DataSource) {
        val tx = install(source)
        val jdbc = JdbcTemplate(source)
        val store = JdbcMemberAuthorityControlStore(source)
        val executor = Executors.newSingleThreadExecutor()

        try {
            source.connection.use { work ->
                work.autoCommit = false
                try {
                    assertEquals(true, lock(work, 1, 2))
                    val callerPID = backend(work)
                    val writerPID = CompletableFuture<Int>()
                    val control = executor.submit<Boolean> {
                        tx.execute {
                            writerPID.complete(requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)))
                            store.setMemberAllowed(MemberId(1), 2, false)
                        } == true
                    }

                    waitForBlock(source, callerPID, writerPID.get(8, TimeUnit.SECONDS))
                    work.commit()
                    assertTrue(control.get(8, TimeUnit.SECONDS))
                    assertEquals(false, lock(work, 1, 2))
                } finally {
                    work.rollback()
                }
            }

            tx.executeWithoutResult { assertTrue(store.setMemberAllowed(MemberId(1), 3, true)) }
            source.connection.use { check ->
                assertNull(lock(check, 1, 2))
                assertEquals(true, lock(check, 1, 4))
                assertNull(lock(check, 999, 4))
                assertNull(lock(check, 1, 0))
            }

            val callerPID = CompletableFuture<Int>()
            val pending = requireNotNull(tx.execute {
                assertTrue(store.setMemberAllowed(MemberId(1), 4, false))
                val writerPID = requireNotNull(jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java))
                val attempt = executor.submit<Boolean?> {
                    source.connection.use { connection ->
                        callerPID.complete(backend(connection))
                        lock(connection, 1, 4)
                    }
                }

                waitForBlock(source, writerPID, callerPID.get(8, TimeUnit.SECONDS))
                attempt
            })
            assertEquals(false, pending.get(8, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(15, TimeUnit.SECONDS))
        }
    }

    fun verifyRoleBoundary(source: DataSource) {
        install(source)
        source.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { statement ->
                    val schema = statement.executeQuery("SELECT current_schema()").use {
                        check(it.next())
                        it.getString(1)
                    }
                    check(Regex("member_authority_test_[0-9a-f]{32}").matches(schema))
                    val role = "${schema}_${name.lowercase()}"
                    statement.execute("CREATE ROLE \"$role\" NOLOGIN")
                    statement.execute("GRANT \"$role\" TO CURRENT_USER")
                    statement.execute("GRANT USAGE ON SCHEMA \"$schema\" TO \"$role\"")
                    statement.executeQuery("SELECT has_function_privilege('$role','$routine(bigint,bigint)','EXECUTE')").use {
                        assertTrue(it.next())
                        assertFalse(it.getBoolean(1))
                    }
                    statement.execute("GRANT EXECUTE ON FUNCTION $routine(bigint,bigint) TO \"$role\"")
                    statement.execute("SET LOCAL ROLE \"$role\"")
                    assertEquals(true, lock(connection, 1, 2))
                    statement.executeQuery("""SELECT
                        has_any_column_privilege('auth_member_access','SELECT'),
                        has_any_column_privilege('auth_member_access','UPDATE'),
                        has_table_privilege('auth_member_access','INSERT,DELETE,TRUNCATE')""".trimIndent()).use {
                        assertTrue(it.next())
                        assertFalse(it.getBoolean(1))
                        assertFalse(it.getBoolean(2))
                        assertFalse(it.getBoolean(3))
                    }
                }
            } finally {
                connection.rollback()
            }
        }
    }

    private fun install(source: DataSource): TransactionTemplate {
        val installer = TransactionTemplate(DataSourceTransactionManager(source))
        val ddl = requireNotNull(javaClass.getResource("/sql/member-authority-$contract-candidate.sql")).readText()
        installer.executeWithoutResult { JdbcTemplate(source).execute(ddl) }
        return installer
    }

    private fun lock(connection: Connection, member: Long, revision: Long): Boolean? =
        connection.prepareStatement("SELECT $routine(?,?)").use { query ->
            query.queryTimeout = 10
            query.setLong(1, member)
            query.setLong(2, revision)
            query.executeQuery().use {
                check(it.next())
                it.getObject(1, Boolean::class.javaObjectType)
            }
        }

    private fun backend(connection: Connection): Int = connection.createStatement().use { statement ->
        statement.executeQuery("SELECT pg_backend_pid()").use {
            check(it.next())
            it.getInt(1)
        }
    }

    private fun waitForBlock(source: DataSource, holding: Int, waiting: Int) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        source.connection.use { connection ->
            connection.prepareStatement("SELECT ?=ANY(pg_blocking_pids(?))").use { query ->
                query.queryTimeout = 5
                query.setInt(1, holding)
                query.setInt(2, waiting)
                while (System.nanoTime() < deadline) {
                    if (query.executeQuery().use { it.next() && it.getBoolean(1) }) return
                    Thread.sleep(15)
                }
            }
        }
        error("Expected PostgreSQL Member lock wait was not observed")
    }
}
