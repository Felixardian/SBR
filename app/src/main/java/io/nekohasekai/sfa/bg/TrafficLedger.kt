package io.nekohasekai.sfa.bg

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.NetworkCapabilities
import android.util.Log
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.connections.ConnectionStore
import io.nekohasekai.sfa.backend.model.Connection
import io.nekohasekai.sfa.utils.CommandClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.max

/**
 * Persistent traffic accounting.
 *
 * The service process keeps a dedicated local-only connection-events
 * subscription for the whole time the core runs and books per-connection
 * deltas into a small SQLite database aggregated by
 * (day, hour, host, outbound, iface, direct). The UI process reads the same
 * database file through the bridge; WAL mode lets those reads proceed while
 * the service process writes.
 *
 * Accounting rules (see [TrafficAggregator]): the reset snapshot that starts
 * every subscription only establishes baselines, so traffic that moved before
 * the subscription (or while it was down) is never booked and restarting the
 * service or the UI never double counts. UPDATE deltas are booked as they
 * arrive and a CLOSED event books whatever final total is still unaccounted.
 */

internal data class TrafficKey(
    val day: Int,
    val hour: Int,
    val host: String,
    val outbound: String,
    val iface: String,
    val direct: Boolean,
    val app: String = "",
)

internal data class TrafficDelta(
    val key: TrafficKey,
    val up: Long = 0,
    val down: Long = 0,
    val requests: Int = 0,
) {
    operator fun plus(other: TrafficDelta): TrafficDelta = TrafficDelta(
        key, up + other.up, down + other.down, requests + other.requests,
    )
}

internal enum class TrafficPeriod { TODAY, WEEK, MONTH, LAST_MONTH }

internal enum class TrafficGroup { HOST, POLICY, IFACE, APP }

internal object TrafficMeta {
    /** Domain when known, otherwise the destination IP without its port. */
    fun hostOf(connection: Connection): String {
        val domain = connection.domain.trim()
        if (domain.isNotEmpty()) return domain
        return hostOfDestination(connection.destination)
    }

    fun hostOfDestination(destination: String): String {
        val value = destination.trim()
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end > 1) return value.substring(1, end)
        }
        val colon = value.lastIndexOf(':')
        // A single trailing :port is stripped; a bare IPv6 address keeps its
        // colons because the last segment is not all digits or there are
        // several colons with no brackets.
        if (colon > 0 && value.indexOf(':') == colon &&
            value.substring(colon + 1).all { it.isDigit() }
        ) {
            return value.substring(0, colon)
        }
        return value.ifEmpty { "unknown" }
    }

    /** The chain head is the outermost outbound (the policy group). */
    fun policyOf(connection: Connection): String =
        connection.chain.firstOrNull { it.isNotBlank() }
            ?: connection.outbound.ifBlank { "unknown" }

    /** Owning app: package name when known, else process name. */
    fun appOf(connection: Connection): String {
        val info = connection.processInfo ?: return "unknown"
        info.packageNames.firstOrNull { it.isNotBlank() }?.let { return it }
        val path = info.processPath.trim()
        if (path.isNotEmpty()) return path.substringAfterLast('/')
        return "unknown"
    }

    fun isDirect(connection: Connection): Boolean =
        connection.outboundType == "direct" || connection.outbound == "direct"

    /** yyyymmdd for [millis] in the device time zone, plus the local hour. */
    fun dayHour(millis: Long): Pair<Int, Int> {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = millis
        return dayInt(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
        ) to calendar.get(Calendar.HOUR_OF_DAY)
    }

    fun dayInt(year: Int, month: Int, day: Int): Int = year * 10000 + month * 100 + day

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        else -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
    }

    /** Inclusive yyyymmdd range covered by [period] relative to the given date. */
    fun periodRange(period: TrafficPeriod, year: Int, month: Int, day: Int): IntRange =
        when (period) {
            TrafficPeriod.TODAY -> dayInt(year, month, day)..dayInt(year, month, day)
            TrafficPeriod.WEEK -> {
                val cal = Calendar.getInstance()
                cal.clear(); cal.set(year, month - 1, day)
                cal.add(Calendar.DAY_OF_YEAR, -6)
                dayInt(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1,
                    cal.get(Calendar.DAY_OF_MONTH))..dayInt(year, month, day)
            }
            TrafficPeriod.MONTH -> dayInt(year, month, 1)..dayInt(year, month, day)
            TrafficPeriod.LAST_MONTH -> {
                val (y, m) = if (month == 1) year - 1 to 12 else year to month - 1
                dayInt(y, m, 1)..dayInt(y, m, daysInMonth(y, m))
            }
        }

    /**
     * Bucket labels for [period]: 24 hour labels for today, day-of-month
     * labels otherwise (the current month stops at today).
     */
    fun bucketLabels(period: TrafficPeriod, year: Int, month: Int, day: Int): List<String> =
        when (period) {
            TrafficPeriod.TODAY -> (0..23).map { it.toString().padStart(2, '0') }
            TrafficPeriod.WEEK -> (6 downTo 0).map { back ->
                val cal = Calendar.getInstance()
                cal.clear(); cal.set(year, month - 1, day)
                cal.add(Calendar.DAY_OF_YEAR, -back)
                "${cal.get(Calendar.MONTH) + 1}/${cal.get(Calendar.DAY_OF_MONTH)}"
            }
            TrafficPeriod.MONTH -> (1..day).map { it.toString() }
            TrafficPeriod.LAST_MONTH -> {
                val (y, m) = if (month == 1) year - 1 to 12 else year to month - 1
                (1..daysInMonth(y, m)).map { it.toString() }
            }
        }

    /** Bucket index for a stored (day, hour) inside [period], or -1 outside. */
    fun bucketIndex(period: TrafficPeriod, day: Int, hour: Int): Int = when (period) {
        TrafficPeriod.TODAY -> hour
        TrafficPeriod.MONTH, TrafficPeriod.LAST_MONTH -> (day % 100) - 1
        // WEEK index is resolved against the range start in stats().
        TrafficPeriod.WEEK -> -1
    }

    /** Oldest day kept: 70 days before the given date, as yyyymmdd. */
    fun retentionCutoff(year: Int, month: Int, day: Int, keepDays: Int = 70): Int {
        val calendar = Calendar.getInstance()
        calendar.clear()
        calendar.set(year, month - 1, day)
        calendar.add(Calendar.DAY_OF_YEAR, -keepDays)
        return dayInt(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH) + 1,
            calendar.get(Calendar.DAY_OF_MONTH),
        )
    }
}

/**
 * Turns connection events into bookable deltas. Pure and single-threaded;
 * the recorder serializes calls.
 *
 * The internal DNS outbound is excluded: it is resolver plumbing, not user
 * traffic, and the connections UI hides it for the same reason.
 */
internal class TrafficAggregator {
    private class Tracked(
        val host: String,
        val outbound: String,
        val direct: Boolean,
        val app: String,
        var countedUp: Long,
        var countedDown: Long,
    )

    private val tracked = HashMap<String, Tracked>()

    val trackedCount: Int get() = tracked.size

    fun apply(
        reset: Boolean,
        events: Sequence<ConnectionStore.Event>,
        day: Int,
        hour: Int,
        iface: String,
    ): List<TrafficDelta> {
        val deltas = LinkedHashMap<TrafficKey, TrafficDelta>()
        fun book(host: String, outbound: String, direct: Boolean, up: Long, down: Long, requests: Int, app: String = "") {
            if (up <= 0 && down <= 0 && requests <= 0) return
            val key = TrafficKey(day, hour, host, outbound, iface, direct, app)
            val delta = TrafficDelta(key, max(up, 0), max(down, 0), requests)
            deltas[key] = deltas[key]?.plus(delta) ?: delta
        }
        fun book(tracked: Tracked, up: Long, down: Long, requests: Int = 0) =
            book(tracked.host, tracked.outbound, tracked.direct, up, down, requests, tracked.app)

        val seen = if (reset) HashSet<String>() else null
        for (event in events) {
            seen?.add(event.id)
            val connection = event.connection
            if (connection != null && connection.outboundType == "dns") {
                tracked.remove(event.id)
                continue
            }
            when (event.type) {
                ConnectionStore.Type.NEW -> {
                    if (connection == null) continue
                    if (connection.closedAt != null) {
                        // Closed history from a reset snapshot. Only book the
                        // remainder of a connection we were already tracking
                        // (it closed while the subscription was down); history
                        // we never saw was booked by whoever saw it live, or
                        // predates accounting, and must not be counted again.
                        val previous = tracked.remove(event.id)
                        if (previous != null) {
                            book(
                                previous,
                                connection.uploadTotal - previous.countedUp,
                                connection.downloadTotal - previous.countedDown,
                            )
                        }
                        continue
                    }
                    val previous = tracked[event.id]
                    when {
                        previous != null -> {
                            // Duplicate NEW (ticker fallback) or a reset
                            // snapshot of a connection we already track. On
                            // reset the gap traffic was unobserved: re-baseline
                            // without booking. Live duplicates book the delta.
                            if (!reset) {
                                book(
                                    previous,
                                    connection.uploadTotal - previous.countedUp,
                                    connection.downloadTotal - previous.countedDown,
                                )
                            }
                            previous.countedUp = max(previous.countedUp, connection.uploadTotal)
                            previous.countedDown = max(previous.countedDown, connection.downloadTotal)
                        }
                        reset -> tracked[event.id] = Tracked(
                            TrafficMeta.hostOf(connection),
                            TrafficMeta.policyOf(connection),
                            TrafficMeta.isDirect(connection),
                            TrafficMeta.appOf(connection),
                            connection.uploadTotal,
                            connection.downloadTotal,
                        )
                        else -> {
                            tracked[event.id] = Tracked(
                                TrafficMeta.hostOf(connection),
                                TrafficMeta.policyOf(connection),
                                TrafficMeta.isDirect(connection),
                                TrafficMeta.appOf(connection),
                                connection.uploadTotal,
                                connection.downloadTotal,
                            )
                            book(
                                TrafficMeta.hostOf(connection),
                                TrafficMeta.policyOf(connection),
                                TrafficMeta.isDirect(connection),
                                connection.uploadTotal,
                                connection.downloadTotal,
                                requests = 1,
                                app = TrafficMeta.appOf(connection),
                            )
                        }
                    }
                }
                ConnectionStore.Type.UPDATE -> {
                    val current = tracked[event.id] ?: continue
                    book(current, event.upload, event.download)
                    current.countedUp += max(event.upload, 0)
                    current.countedDown += max(event.download, 0)
                }
                ConnectionStore.Type.CLOSED -> {
                    val previous = tracked.remove(event.id)
                    when {
                        previous != null && connection != null -> book(
                            previous,
                            connection.uploadTotal - previous.countedUp,
                            connection.downloadTotal - previous.countedDown,
                        )
                        previous == null && connection != null && !reset -> {
                            // Opened and closed without a NEW reaching us on
                            // this subscription; book its final totals once.
                            book(
                                TrafficMeta.hostOf(connection),
                                TrafficMeta.policyOf(connection),
                                TrafficMeta.isDirect(connection),
                                connection.uploadTotal,
                                connection.downloadTotal,
                                requests = 1,
                                app = TrafficMeta.appOf(connection),
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
        if (seen != null) {
            // Anything tracked but absent from the reset snapshot closed
            // while unsubscribed; its remainder is unknowable, so drop it
            // rather than booking a guess later.
            tracked.keys.retainAll(seen)
        }
        return deltas.values.toList()
    }
}

internal data class TrafficBucketRow(val index: Int, val direct: Boolean, val up: Long, val down: Long)

internal object TrafficStatsAssembly {
    fun buckets(labels: List<String>, rows: List<TrafficBucketRow>): List<Map<String, Any?>> {
        val up = LongArray(labels.size)
        val down = LongArray(labels.size)
        val proxy = LongArray(labels.size)
        val direct = LongArray(labels.size)
        for (row in rows) {
            if (row.index !in labels.indices) continue
            up[row.index] += row.up
            down[row.index] += row.down
            if (row.direct) direct[row.index] += row.up + row.down
            else proxy[row.index] += row.up + row.down
        }
        return labels.mapIndexed { index, label ->
            mapOf<String, Any?>(
                "label" to label,
                "up" to up[index],
                "down" to down[index],
                "proxy" to proxy[index],
                "direct" to direct[index],
            )
        }
    }
}

/**
 * SQLite storage shared by the service process (writer) and the UI process
 * (reader). One row per aggregation key; writes are batched upserts in a
 * single transaction.
 */
internal class TrafficStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // WAL is what makes cross-process reads safe while the service
        // process holds the write connection.
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE traffic (
                day INTEGER NOT NULL,
                hour INTEGER NOT NULL,
                host TEXT NOT NULL,
                outbound TEXT NOT NULL,
                iface TEXT NOT NULL,
                direct INTEGER NOT NULL,
                app TEXT NOT NULL DEFAULT '',
                up INTEGER NOT NULL DEFAULT 0,
                down INTEGER NOT NULL DEFAULT 0,
                requests INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (day, hour, host, outbound, iface, direct, app)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX traffic_day ON traffic (day)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v2 adds the app dimension; existing rows keep app=''.
            runCatching { db.execSQL("ALTER TABLE traffic ADD COLUMN app TEXT NOT NULL DEFAULT ''") }
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // PRAGMA returns a row, so execSQL rejects it ("Queries can be
        // performed using SQLiteDatabase query or rawQuery methods only").
        db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
    }

    private var lastPrunedDay = -1

    fun write(deltas: List<TrafficDelta>) {
        if (deltas.isEmpty()) return
        val db = writableDatabase
        synchronized(writeLock) {
            val today = TrafficMeta.dayHour(System.currentTimeMillis()).first
            if (today != lastPrunedDay) {
                val now = Calendar.getInstance()
                prune(TrafficMeta.retentionCutoff(
                    now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH),
                ))
                lastPrunedDay = today
            }
            db.beginTransaction()
            try {
                // minSdk 24 predates UPSERT syntax, so update-then-insert.
                val update = db.compileStatement(
                    "UPDATE traffic SET up = up + ?, down = down + ?, requests = requests + ? " +
                        "WHERE day = ? AND hour = ? AND host = ? AND outbound = ? AND iface = ? AND direct = ? AND app = ?",
                )
                val insert = db.compileStatement(
                    "INSERT OR IGNORE INTO traffic (day, hour, host, outbound, iface, direct, app, up, down, requests) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                )
                // Limit newly created detail rows per hour. Older databases are
                // never truncated. Fold overflow by hour and direction, not by host.
                val counts = mutableMapOf<Pair<Int, Int>, Int>()
                for (delta in deltas) {
                    val bucket = delta.key.day to delta.key.hour
                    val count = counts.getOrPut(bucket) {
                        db.rawQuery(
                            "SELECT COUNT(*) FROM traffic WHERE day = ? AND hour = ?",
                            arrayOf(bucket.first.toString(), bucket.second.toString()),
                        ).use { it.moveToFirst(); it.getInt(0) }
                    }
                    val key = if (count >= 4096) delta.key.summary() else delta.key
                    update.bindLong(1, delta.up)
                    update.bindLong(2, delta.down)
                    update.bindLong(3, delta.requests.toLong())
                    update.bindLong(4, key.day.toLong())
                    update.bindLong(5, key.hour.toLong())
                    update.bindString(6, key.host)
                    update.bindString(7, key.outbound)
                    update.bindString(8, key.iface)
                    update.bindLong(9, if (key.direct) 1 else 0)
                    update.bindString(10, key.app)
                    if (update.executeUpdateDelete() == 0) {
                        insert.bindLong(1, key.day.toLong())
                        insert.bindLong(2, key.hour.toLong())
                        insert.bindString(3, key.host)
                        insert.bindString(4, key.outbound)
                        insert.bindString(5, key.iface)
                        insert.bindLong(6, if (key.direct) 1 else 0)
                        insert.bindString(7, key.app)
                        insert.bindLong(8, delta.up)
                        insert.bindLong(9, delta.down)
                        insert.bindLong(10, delta.requests.toLong())
                        if (insert.executeInsert() != -1L) counts[bucket] = count + 1
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun prune(cutoffDay: Int) {
        synchronized(writeLock) {
            writableDatabase.delete("traffic", "day < ?", arrayOf(cutoffDay.toString()))
        }
    }

    fun todayTotals(day: Int): Map<String, Any?> {
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(up), 0), COALESCE(SUM(down), 0) FROM traffic WHERE day = ?",
            arrayOf(day.toString()),
        ).use { cursor ->
            cursor.moveToFirst()
            return mapOf("up" to cursor.getLong(0), "down" to cursor.getLong(1))
        }
    }

    fun stats(period: TrafficPeriod, group: TrafficGroup, nowMillis: Long): Map<String, Any?> {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = nowMillis
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val range = TrafficMeta.periodRange(period, year, month, day)
        val labels = TrafficMeta.bucketLabels(period, year, month, day)
        val db = readableDatabase
        val rangeArgs = arrayOf(range.first.toString(), range.last.toString())

        var proxyUp = 0L
        var proxyDown = 0L
        var directUp = 0L
        var directDown = 0L
        db.rawQuery(
            "SELECT direct, COALESCE(SUM(up), 0), COALESCE(SUM(down), 0) FROM traffic " +
                "WHERE day BETWEEN ? AND ? GROUP BY direct",
            rangeArgs,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getInt(0) != 0) {
                    directUp = cursor.getLong(1)
                    directDown = cursor.getLong(2)
                } else {
                    proxyUp = cursor.getLong(1)
                    proxyDown = cursor.getLong(2)
                }
            }
        }

        val bucketRows = mutableListOf<TrafficBucketRow>()
        db.rawQuery(
            "SELECT day, hour, direct, COALESCE(SUM(up), 0), COALESCE(SUM(down), 0) FROM traffic " +
                "WHERE day BETWEEN ? AND ? GROUP BY day, hour, direct",
            rangeArgs,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                bucketRows += TrafficBucketRow(
                    index = if (period == TrafficPeriod.WEEK) {
                        // Days between range start and this row's day.
                        val start = Calendar.getInstance().apply {
                            clear(); set(range.first / 10000, range.first / 100 % 100 - 1, range.first % 100)
                        }
                        val rowDay = cursor.getInt(0)
                        val cal = Calendar.getInstance().apply {
                            clear(); set(rowDay / 10000, rowDay / 100 % 100 - 1, rowDay % 100)
                        }
                        ((cal.timeInMillis - start.timeInMillis) / 86_400_000L).toInt()
                    } else TrafficMeta.bucketIndex(period, cursor.getInt(0), cursor.getInt(1)),
                    direct = cursor.getInt(2) != 0,
                    up = cursor.getLong(3),
                    down = cursor.getLong(4),
                )
            }
        }

        val column = when (group) {
            TrafficGroup.HOST -> "host"
            TrafficGroup.POLICY -> "outbound"
            TrafficGroup.IFACE -> "iface"
            TrafficGroup.APP -> "app"
        }
        val rows = mutableListOf<Map<String, Any?>>()
        db.rawQuery(
            "SELECT $column, COALESCE(SUM(requests), 0), COALESCE(SUM(up), 0), COALESCE(SUM(down), 0) " +
                "FROM traffic WHERE day BETWEEN ? AND ? GROUP BY $column " +
                "ORDER BY SUM(up) + SUM(down) DESC LIMIT 200",
            rangeArgs,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += mapOf<String, Any?>(
                    "name" to cursor.getString(0),
                    "requests" to cursor.getLong(1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    "up" to cursor.getLong(2),
                    "down" to cursor.getLong(3),
                )
            }
        }

        return mapOf(
            "totalUp" to proxyUp + directUp,
            "totalDown" to proxyDown + directDown,
            "proxyUp" to proxyUp,
            "proxyDown" to proxyDown,
            "directUp" to directUp,
            "directDown" to directDown,
            "buckets" to TrafficStatsAssembly.buckets(labels, bucketRows),
            "rows" to rows,
            "rankings" to TrafficGroup.entries.associate { g ->
                val col = when (g) {
                    TrafficGroup.HOST -> "host"; TrafficGroup.POLICY -> "outbound"
                    TrafficGroup.IFACE -> "iface"; TrafficGroup.APP -> "app"
                }
                val list = mutableListOf<Map<String, Any?>>()
                db.rawQuery(
                    "SELECT $col, COALESCE(SUM(requests), 0), COALESCE(SUM(up), 0), COALESCE(SUM(down), 0) " +
                        "FROM traffic WHERE day BETWEEN ? AND ? GROUP BY $col " +
                        "ORDER BY SUM(up) + SUM(down) DESC LIMIT 100",
                    rangeArgs,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(0).orEmpty()
                        list += mapOf<String, Any?>(
                            "name" to name.ifEmpty { "unknown" },
                            "requests" to cursor.getLong(1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                            "up" to cursor.getLong(2), "down" to cursor.getLong(3),
                        )
                    }
                }
                g.name to list
            },
        )
    }

    companion object {
        private const val DATABASE_NAME = "traffic.db"
        private const val DATABASE_VERSION = 2
        private val writeLock = Any()
    }
}

/**
 * Owns the always-on accounting subscription in the service process. It uses
 * its own local-only [CommandClient], independent from the UI connections
 * view model, and reconnects with backoff when the core reloads or the
 * stream drops. Deltas are merged in memory and flushed to SQLite every
 * [FLUSH_INTERVAL_MS] or when the pending key count reaches
 * [FLUSH_KEY_THRESHOLD], never per event.
 */
internal class TrafficRecorder(context: Context) : CommandClient.Handler {
    // Lazy: BoxService is constructed from ProxyService's initializer, before
    // the Service is attached, so touching context.applicationContext here
    // crashes the backend process on startup. By start()/stop() time the
    // service is attached.
    private val store by lazy { TrafficStore(context) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = CommandClient(
        scope,
        CommandClient.ConnectionType.Connections,
        this,
        localOnly = true,
    )
    private val aggregator = TrafficAggregator()
    private val lock = Any()
    private val pending = PendingTraffic()
    private val flushing = java.util.concurrent.atomic.AtomicBoolean()

    @Volatile private var running = false
    @Volatile private var lastIface = "unknown"
    private var flushJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            scheduleFlushLocked()
            reconnectAttempt = 0
        }
        scope.launch {
            runCatching {
                val calendar = Calendar.getInstance()
                store.prune(
                    TrafficMeta.retentionCutoff(
                        calendar.get(Calendar.YEAR),
                        calendar.get(Calendar.MONTH) + 1,
                        calendar.get(Calendar.DAY_OF_MONTH),
                    ),
                )
            }.onFailure { Log.w(TAG, "Unable to prune traffic history", it) }
        }
        client.connect()
    }

    /**
     * Stops the subscription and flushes synchronously. Events already in
     * flight after this call still merge into pending and flush themselves,
     * so final CLOSED remainders racing the core shutdown are not lost.
     */
    fun stop() {
        val wasRunning = synchronized(lock) {
            val previous = running
            running = false
            flushJob?.cancel()
            flushJob = null
            previous
        }
        reconnectJob?.cancel()
        reconnectJob = null
        if (wasRunning) client.disconnect()
        flush()
    }

    override fun onConnected() {
        reconnectAttempt = 0
    }

    override fun onDisconnected() = scheduleReconnect()

    override fun onConnectionError(message: String) {
        Log.w(TAG, "Traffic accounting connection error: $message")
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (!running) return
        synchronized(lock) {
            if (reconnectJob?.isActive == true) return
            val backoff = minOf(1_000L shl reconnectAttempt.coerceAtMost(5), 30_000L)
            reconnectAttempt++
            reconnectJob = scope.launch {
                delay(backoff)
                if (running) client.connect()
            }
        }
    }

    // Invoked on the native stream thread; keep it to in-memory merging.
    override fun writeConnectionEvents(events: ConnectionEvents) {
        val iterator = events.iterator()
        val updates = sequence {
            while (iterator.hasNext()) {
                val event = iterator.next()
                val type = when (event.type.toLong()) {
                    Libbox.ConnectionEventNew -> ConnectionStore.Type.NEW
                    Libbox.ConnectionEventUpdate -> ConnectionStore.Type.UPDATE
                    Libbox.ConnectionEventClosed -> ConnectionStore.Type.CLOSED
                    else -> continue
                }
                yield(
                    ConnectionStore.Event(
                        type, event.id,
                        if (type == ConnectionStore.Type.UPDATE) null else event.connection?.let(Connection::from),
                        event.uplinkDelta, event.downlinkDelta, event.closedAt,
                    ),
                )
            }
        }
        val (day, hour) = TrafficMeta.dayHour(System.currentTimeMillis())
        val iface = currentIface()
        val shouldFlush: Boolean
        synchronized(lock) {
            val deltas = aggregator.apply(events.reset, updates, day, hour, iface)
            for (delta in deltas) {
                pending.merge(delta)
            }
            scheduleFlushLocked()
            shouldFlush = pending.size >= FLUSH_KEY_THRESHOLD || (!running && pending.size != 0)
        }
        if (shouldFlush && flushing.compareAndSet(false, true)) {
            scope.launch {
                try {
                    flush()
                } finally {
                    flushing.set(false)
                }
            }
        }
    }

    // One deadline per nonempty batch. New events do not postpone it.
    // Under lock, including retries after a transient store failure.
    private fun scheduleFlushLocked() {
        if (!running || pending.size == 0 || flushJob != null) return
        flushJob = scope.launch {
            delay(FLUSH_INTERVAL_MS)
            flush(coroutineContext[Job])
        }
    }

    private fun flush(owner: Job? = null) {
        val batch = synchronized(lock) {
            if (owner != null && flushJob !== owner) return
            if (owner == null) flushJob?.cancel()
            flushJob = null
            if (pending.size == 0) return
            pending.drain()
        }
        runCatching { store.write(batch) }
            .onFailure { error ->
                Log.w(TAG, "Unable to write traffic batch", error)
                // Requeue so a transient SQLite lock does not lose the batch;
                // the next flush (or stop) retries it.
                synchronized(lock) {
                    for (delta in batch) {
                        pending.merge(delta)
                    }
                    scheduleFlushLocked()
                }
            }
    }

    /**
     * Default-network type at accounting time. The monitor tracks the
     * underlying (non-VPN) default network; the last known value is kept so
     * brief monitor gaps during shutdown do not reclassify final deltas.
     */
    private fun currentIface(): String {
        val capabilities = DefaultNetworkMonitor.networkState?.capabilities
        val iface = when {
            capabilities == null -> null
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> null
        }
        if (iface != null) lastIface = iface
        return lastIface
    }

    companion object {
        private const val TAG = "TrafficRecorder"
        private const val FLUSH_INTERVAL_MS = 30_000L
        private const val FLUSH_KEY_THRESHOLD = 256
    }
}
