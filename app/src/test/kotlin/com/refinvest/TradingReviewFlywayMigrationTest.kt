package com.refinvest

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@EnabledIfEnvironmentVariable(named = "TRADING_REVIEW_TEST_JDBC_URL", matches = ".+")
class TradingReviewFlywayMigrationTest {
    @Test
    fun `Flyway migrates an existing PostgreSQL schema`() {
        val url = requireNotNull(System.getenv("TRADING_REVIEW_TEST_JDBC_URL"))
        val user = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_USER"))
        val password = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_PASSWORD"))
        val schema = "trading_flyway_test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE SCHEMA $schema")
                statement.execute("CREATE TABLE $schema.members (id BIGINT PRIMARY KEY, role VARCHAR(20) NOT NULL, created_at TIMESTAMPTZ NOT NULL)")
            }
            try {
                val flyway = Flyway.configure().dataSource(url, user, password).schemas(schema)
                    .baselineOnMigrate(true).baselineVersion("0")
                    .locations("classpath:db/migration").load()
                assertEquals(24, flyway.migrate().migrationsExecuted)
                assertEquals(0, flyway.migrate().migrationsExecuted)
                connection.schema = schema
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name='refresh_session_family_locks'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                }
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name IN ('backtest_quotas','backtest_capacities','backtest_capacity_reservations')")
                        .use { result -> result.next(); assertEquals(3, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name IN ('trading_accounts','trading_books','trading_idempotency','trading_deletion_requests','trading_import_sessions','trading_source_artifacts')")
                        .use { result -> result.next(); assertEquals(6, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name IN ('trading_normalization_runs','trading_normalization_attempts','trading_normalization_dispatches','trading_normalization_audit','trading_artifact_read_grants')")
                        .use { result -> result.next(); assertEquals(5, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.columns WHERE table_schema='$schema' AND table_name='trading_normalization_runs' AND column_name='input_identity_json'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.columns WHERE table_schema='$schema' AND table_name='trading_normalization_runs' AND column_name='result_delivery_policy_json'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.columns WHERE table_schema='$schema' AND table_name='trading_normalization_staged_items' AND column_name='item_sort_key'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name IN ('trading_normalization_result_staging','trading_normalization_staged_items','trading_ledger_revisions','trading_source_evidence_snapshots','trading_records','trading_ledger_revision_records','trading_ledger_review_units','trading_ledger_allocations','trading_normalization_ack_dispatches')")
                        .use { result -> result.next(); assertEquals(9, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM information_schema.tables WHERE table_schema='$schema' AND table_name='trading_ledger_analytics_supplement'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                    statement.executeQuery("SELECT count(*) FROM pg_trigger t JOIN pg_class c ON c.oid=t.tgrelid JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='$schema' AND t.tgname='trading_ledger_revision_no_update'")
                        .use { result -> result.next(); assertEquals(1, result.getInt(1)) }
                }
            } finally {
                connection.schema = "public"
                connection.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    @Test
    fun `V22 gives every published member the evidence of its own Book without changing the ledger`() {
        val url = requireNotNull(System.getenv("TRADING_REVIEW_TEST_JDBC_URL"))
        val user = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_USER"))
        val password = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_PASSWORD"))
        val schema = "trading_flyway_test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA $schema") }
            try {
                connection.schema = schema
                fun flyway(target: String) = Flyway.configure().dataSource(url, user, password).schemas(schema)
                    .locations("classpath:db/migration").target(target).load()
                connection.createStatement().use {
                    it.execute("CREATE TABLE members (id BIGINT PRIMARY KEY, role VARCHAR(20) NOT NULL, created_at TIMESTAMPTZ NOT NULL)")
                }
                Flyway.configure().dataSource(url, user, password).schemas(schema).baselineOnMigrate(true)
                    .baselineVersion("0").locations("classpath:db/migration").target("21").load().migrate()
                connection.execute("INSERT INTO members VALUES (1,'USER',now())")
                connection.execute("""INSERT INTO trading_accounts(id,owner_member_id,venue,display_name,status,created_at,updated_at)
                    VALUES (10,1,'BINANCE','A','ACTIVE',now(),now())""")
                // Two Books hold the same record ID, so the backfill must not cross them.
                seedRevision(connection, 20, "evidence-20")
                seedRevision(connection, 30, "evidence-30")
                val ledger = listOf("trading_records", "trading_ledger_revisions", "trading_source_evidence_snapshots",
                    "trading_ledger_review_units", "trading_ledger_allocations")
                fun rows(table: String, drop: String = "") = connection.strings(
                    "SELECT (to_jsonb(t)$drop)::text FROM $table t ORDER BY 1")
                val before = ledger.associateWith { rows(it) }
                val members = rows("trading_ledger_revision_records")

                assertEquals(1, flyway("22").migrate().migrationsExecuted)

                assertEquals(before, ledger.associateWith { rows(it) })
                assertEquals(members, rows("trading_ledger_revision_records", " - 'source_evidence_snapshot_id'"))
                assertEquals(listOf("20:fee:evidence-20", "20:record:evidence-20", "30:fee:evidence-30", "30:record:evidence-30"),
                    connection.strings("""SELECT trading_book_id||':'||record_id||':'||source_evidence_snapshot_id
                        FROM trading_ledger_revision_records ORDER BY 1"""))
                assertEquals(listOf("PRIMARY KEY (trading_book_id, record_id, source_evidence_snapshot_id)"),
                    connection.strings("""SELECT pg_get_constraintdef(oid) FROM pg_constraint
                        WHERE conrelid='trading_records'::regclass AND contype='p'"""))

                fun refused(state: String, sql: String) =
                    assertEquals(state, assertFailsWith<SQLException> { connection.execute(sql) }.sqlState)
                // The immutability trigger is back, and a Writer that does not know the column is refused.
                refused("P0001", "UPDATE trading_ledger_revision_records SET source_evidence_snapshot_id='other'")
                refused("P0001", "UPDATE trading_records SET record_json='{}'")
                refused("23502", """INSERT INTO trading_ledger_revision_records(revision_id,trading_book_id,record_id,semantic_order_key)
                    SELECT id,20,'late','late' FROM trading_ledger_revisions WHERE trading_book_id=20""")
                refused("23503", """INSERT INTO trading_ledger_revision_records
                    (revision_id,trading_book_id,record_id,source_evidence_snapshot_id,semantic_order_key)
                    SELECT id,20,'late','evidence-20','late' FROM trading_ledger_revisions WHERE trading_book_id=20""")
                // The same record ID now fits again under other evidence, and only there.
                connection.execute("""INSERT INTO trading_source_evidence_snapshots
                    SELECT trading_book_id,import_session_id,'evidence-21',source_artifact_id,2,evidence_schema_version,
                        masking_policy_version,evidence_json FROM trading_source_evidence_snapshots WHERE trading_book_id=20""")
                connection.execute("INSERT INTO trading_records VALUES (20,'record','evidence-21',repeat('a',64),'{}')")
                refused("23505", "INSERT INTO trading_records VALUES (20,'record','evidence-21',repeat('b',64),'{}')")
            } finally {
                connection.schema = "public"
                connection.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    @Test
    fun `V23 lets a record deletion find its members by index`() {
        val url = requireNotNull(System.getenv("TRADING_REVIEW_TEST_JDBC_URL"))
        val user = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_USER"))
        val password = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_PASSWORD"))
        val schema = "trading_flyway_test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA $schema") }
            try {
                connection.schema = schema
                connection.execute("CREATE TABLE members (id BIGINT PRIMARY KEY, role VARCHAR(20) NOT NULL, created_at TIMESTAMPTZ NOT NULL)")
                fun flyway(target: String) = Flyway.configure().dataSource(url, user, password).schemas(schema)
                    .baselineOnMigrate(true).baselineVersion("0").locations("classpath:db/migration").target(target).load()
                flyway("21").migrate()
                connection.execute("INSERT INTO members VALUES (1,'USER',now())")
                connection.execute("""INSERT INTO trading_accounts(id,owner_member_id,venue,display_name,status,created_at,updated_at)
                    VALUES (10,1,'BINANCE','A','ACTIVE',now(),now())""")
                seedRevision(connection, 20, "evidence-20")
                flyway("22").migrate()
                // 5,000 published members stay. 100 more records have no member left, as in a purge.
                connection.execute("""INSERT INTO trading_records
                    SELECT 20,kind||n,'evidence-20',md5(kind||n)||md5(kind||n),'{}'
                    FROM (SELECT 'kept-' kind,generate_series(1,5000) n UNION ALL SELECT 'purged-',generate_series(1,100)) r""")
                connection.execute("""INSERT INTO trading_ledger_revision_records
                    (revision_id,trading_book_id,record_id,source_evidence_snapshot_id,semantic_order_key)
                    SELECT v.id,20,r.record_id,r.source_evidence_snapshot_id,r.record_id
                    FROM trading_records r, trading_ledger_revisions v WHERE r.record_id LIKE 'kept-%'""")

                assertEquals(1, flyway("23").migrate().migrationsExecuted)
                connection.execute("ANALYZE trading_ledger_revision_records")

                // Counters of the open transaction, so they hold only the FK checks of this DELETE.
                connection.autoCommit = false
                assertEquals(100, connection.createStatement().use {
                    it.executeUpdate("DELETE FROM trading_records WHERE trading_book_id=20 AND record_id LIKE 'purged-%'")
                })
                assertEquals(listOf("100:0"), connection.strings("""SELECT
                    pg_stat_get_xact_numscans('trading_ledger_revision_records_record_row_idx'::regclass)||':'||
                    pg_stat_get_xact_numscans('trading_ledger_revision_records'::regclass)"""))
                // The FK itself still protects a record that a member names.
                assertEquals("23503", assertFailsWith<SQLException> {
                    connection.execute("DELETE FROM trading_records WHERE trading_book_id=20 AND record_id='kept-1'")
                }.sqlState)
            } finally {
                connection.rollbackIfOpen()
                connection.schema = "public"
                connection.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    @Test
    fun `V24 lets a member or review unit deletion find its allocations by index`() {
        val url = requireNotNull(System.getenv("TRADING_REVIEW_TEST_JDBC_URL"))
        val user = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_USER"))
        val password = requireNotNull(System.getenv("TRADING_REVIEW_TEST_DB_PASSWORD"))
        val schema = "trading_flyway_test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url, user, password).use { connection ->
            connection.createStatement().use { it.execute("CREATE SCHEMA $schema") }
            try {
                connection.schema = schema
                connection.execute("CREATE TABLE members (id BIGINT PRIMARY KEY, role VARCHAR(20) NOT NULL, created_at TIMESTAMPTZ NOT NULL)")
                fun flyway(target: String) = Flyway.configure().dataSource(url, user, password).schemas(schema)
                    .baselineOnMigrate(true).baselineVersion("0").locations("classpath:db/migration").target(target).load()
                flyway("21").migrate()
                connection.execute("INSERT INTO members VALUES (1,'USER',now())")
                connection.execute("""INSERT INTO trading_accounts(id,owner_member_id,venue,display_name,status,created_at,updated_at)
                    VALUES (10,1,'BINANCE','A','ACTIVE',now(),now())""")
                seedRevision(connection, 20, "evidence-20")
                flyway("23").migrate()
                // One Revision keeps 5,000 allocations. 100 more members and units have no allocation left, as in a purge.
                val rows = "(SELECT 'kept-' kind,generate_series(1,5000) n UNION ALL SELECT 'purged-',generate_series(1,100)) r"
                connection.execute("""INSERT INTO trading_records
                    SELECT 20,kind||n,'evidence-20',md5(kind||n)||md5(kind||n),'{}' FROM $rows""")
                connection.execute("""INSERT INTO trading_ledger_revision_records
                    (revision_id,trading_book_id,record_id,source_evidence_snapshot_id,semantic_order_key)
                    SELECT v.id,20,kind||n,'evidence-20',kind||n FROM trading_ledger_revisions v, $rows""")
                connection.execute("""INSERT INTO trading_ledger_review_units
                    SELECT v.id,kind||n,'{}' FROM trading_ledger_revisions v, $rows""")
                connection.execute("""INSERT INTO trading_ledger_allocations(revision_id,allocation_id,review_unit_id,record_id,allocation_json)
                    SELECT v.id,kind||n,kind||n,kind||n,'{}' FROM trading_ledger_revisions v, $rows WHERE kind='kept-'""")
                val before = connection.strings("SELECT to_jsonb(a)::text FROM trading_ledger_allocations a ORDER BY 1")

                assertEquals(1, flyway("24").migrate().migrationsExecuted)
                assertEquals(before, connection.strings("SELECT to_jsonb(a)::text FROM trading_ledger_allocations a ORDER BY 1"))
                connection.execute("ANALYZE trading_ledger_allocations")

                // The counters still hold earlier reads of this connection, so only the difference belongs to the FK checks.
                connection.autoCommit = false
                fun scans() = listOf("trading_ledger_allocations_record_idx", "trading_ledger_allocations_unit_idx",
                    "trading_ledger_allocations_pkey", "trading_ledger_allocations").map {
                    connection.strings("SELECT pg_stat_get_xact_numscans('$it'::regclass)").single().toInt()
                }
                val start = scans()
                fun added() = scans().zip(start) { now, then -> now - then }
                fun purge(table: String, column: String) = connection.createStatement().use {
                    it.executeUpdate("DELETE FROM $table WHERE $column LIKE 'purged-%'")
                }
                assertEquals(100, purge("trading_ledger_revision_records", "record_id"))
                assertEquals(listOf(100, 0, 0, 0), added())
                assertEquals(100, purge("trading_ledger_review_units", "review_unit_id"))
                assertEquals(listOf(100, 100, 0, 0), added())
                connection.commit()

                // The FKs still protect a member and a unit that an allocation names.
                listOf("trading_ledger_revision_records WHERE record_id", "trading_ledger_review_units WHERE review_unit_id").forEach {
                    assertEquals("23503", assertFailsWith<SQLException> {
                        connection.execute("DELETE FROM $it='kept-1'")
                    }.sqlState)
                    connection.rollback()
                }
            } finally {
                connection.rollbackIfOpen()
                connection.schema = "public"
                connection.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    /** One accepted Session of [book] with a published Revision of two records. */
    private fun seedRevision(connection: Connection, book: Long, evidence: String) {
        val run = UUID.randomUUID()
        val revision = UUID.randomUUID()
        val session = book + 1
        val v1 = "'TRADING_NORMALIZATION_RESULT_V1','TRADING_NORMALIZATION_RESULT_HASH_V1'"
        listOf(
            """INSERT INTO trading_books(id,account_id,owner_member_id,venue,display_name,product_family,position_mode,
                settlement_asset,review_timezone,status,created_at,updated_at)
                VALUES ($book,10,1,'BINANCE','B','LINEAR_PERPETUAL','ONE_WAY','USDT','UTC','ACTIVE',now(),now())""",
            """INSERT INTO trading_import_sessions(id,trading_book_id,owner_member_id,source_timezone,review_timezone,
                declared_position_mode,data_policy_version,retention_policy,masking_policy_version,evidence_retention,
                deletion_policy_version,version_set_json,status,created_at,updated_at)
                VALUES ($session,$book,1,'UTC','UTC','ONE_WAY','D','R','M','BOOK_LIFECYCLE','P','{}','ACCEPTED',now(),now())""",
            """INSERT INTO trading_source_artifacts(id,import_session_id,artifact_role,content_type,byte_size,content_sha256,
                dialect_candidate,object_key,wrapped_dek,key_version,upload_status,retention_status,uploaded_at,raw_expires_at)
                VALUES (${book + 2},$session,'TRADE_HISTORY','text/csv',1,repeat('a',64),'AUTO','objects/$book','x','k',
                'UPLOADED','ACTIVE',now(),now())""",
            """INSERT INTO trading_normalization_runs(id,import_session_id,trading_book_id,owner_member_id,input_fingerprint,
                logical_key,input_json,target_version_set_json,instrument_terms_json,data_policy_version,retry_policy_version,
                retry_policy_json,deletion_generation,status,current_attempt,attempt_token,next_attempt_at,created_at,updated_at,
                result_schema_version,result_hash_specification_version)
                VALUES ('$run',$session,$book,1,repeat('a',64),repeat('b',64),'{}','{}','[]','D','R','{}',0,'PUBLISHED',1,
                gen_random_uuid(),now(),now(),now(),$v1)""",
            """INSERT INTO trading_ledger_revisions VALUES ('$revision','$run',$book,$session,1,repeat('a',64),'H','{}','{}',
                $v1,repeat('c',64),repeat('d',64),repeat('e',64),'{}','[]','[]','{}','{}','[]',now())""",
            """INSERT INTO trading_source_evidence_snapshots
                VALUES ($book,$session,'$evidence',${book + 2},1,'E','M','{"book":$book}')""",
            """INSERT INTO trading_records VALUES ($book,'record','$evidence',repeat('a',64),'{"book":$book}'),
                ($book,'fee','$evidence',repeat('b',64),'{"book":$book}')""",
            """INSERT INTO trading_ledger_revision_records
                VALUES ('$revision',$book,'record','record'),('$revision',$book,'fee','fee')""",
            "INSERT INTO trading_ledger_review_units VALUES ('$revision','unit','{}')",
            "INSERT INTO trading_ledger_allocations VALUES ('$revision','allocation','unit','record','{}')",
            "UPDATE trading_books SET latest_ledger_revision_id='$revision' WHERE id=$book",
        ).forEach { connection.execute(it) }
    }

    private fun Connection.rollbackIfOpen() { if (!autoCommit) { rollback(); autoCommit = true } }
    private fun Connection.execute(sql: String) { createStatement().use { it.execute(sql) } }
    private fun Connection.strings(sql: String): List<String> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
    }
}
