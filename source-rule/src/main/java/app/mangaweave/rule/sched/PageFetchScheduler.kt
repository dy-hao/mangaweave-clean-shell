package app.mangaweave.rule.sched

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap

/**
 * 按 host 的 AIMD 并发控制（Additive Increase / Multiplicative Decrease）。
 *
 * - 初始 [initialLimit]（默认 3），连续成功 [growAfter] 次 +1，上限 [maxLimit]（默认 8）；
 * - 失败（403/429/超时/解析异常）立即减半并进入 [cooldownMs] 冷却；
 * - 每个 host 一个实例，互不影响；实例通过 [HostGovernors] 跨 gallery 会话共享。
 */
class HostAimdGovernor(
    val host: String,
    private val initialLimit: Int = 3,
    private val maxLimit: Int = 8,
    private val minLimit: Int = 1,
    private val cooldownMs: Long = 6_000,
    private val growAfter: Int = 3,
) {
    data class Stats(
        val host: String,
        val limit: Int,
        val inFlight: Int,
        val fallbacks: Int,
        val cooldownLeftMs: Long,
    )

    private val lock = Mutex()
    private var limit = initialLimit
    private var inFlight = 0
    private var streak = 0
    private var fallbacks = 0
    private var cooldownUntil = 0L

    /** 拿一个并发额度；冷却期内等待，额度满时短暂轮询（避免额外的等待队列常驻）。 */
    suspend fun acquire() {
        while (true) {
            val waitMs = lock.withLock {
                val now = System.currentTimeMillis()
                when {
                    now < cooldownUntil -> cooldownUntil - now
                    inFlight < limit -> {
                        inFlight++
                        0L
                    }
                    else -> 20L
                }
            }
            if (waitMs == 0L) return
            delay(waitMs)
        }
    }

    suspend fun release(success: Boolean) {
        lock.withLock {
            if (inFlight > 0) inFlight--
            if (success) {
                streak++
                if (streak >= growAfter && limit < maxLimit) {
                    limit++
                    streak = 0
                }
            } else {
                fallbacks++
                limit = (limit / 2).coerceAtLeast(minLimit)
                streak = 0
                cooldownUntil = System.currentTimeMillis() + cooldownMs
            }
        }
    }

    suspend fun snapshot(): Stats = lock.withLock {
        Stats(host, limit, inFlight, fallbacks, (cooldownUntil - System.currentTimeMillis()).coerceAtLeast(0))
    }
}

/** 全局按 host 共享 AIMD 状态；不同站点互不传染。 */
object HostGovernors {
    private val map = ConcurrentHashMap<String, HostAimdGovernor>()

    fun of(host: String): HostAimdGovernor =
        map.computeIfAbsent(host) { HostAimdGovernor(it) }
}

/**
 * 可复用的分页抓取调度器：有界优先队列 + 单飞 + 焦点抢占 + AIMD 并发。
 *
 * 优先级约定（数值越小越先执行）：
 * - 当前阅读页及后 5 页：0..4；
 * - 末页：5；
 * - 其余：20 + 页号（按页序）。
 *
 * 用户快速连翻时，[setFocus] 会重排队列，并把离新位置很远的**尚未开始**的页移出队列（计入 cancelled），
 * 焦点稳定 600ms 后再放回；整个过程中同一页最多只有一个在途请求。
 */
class PageFetchScheduler(
    private val host: String,
    private val scope: CoroutineScope,
    private val total: Int,
    private val focusProvider: (() -> Int)? = null,
    private val capacity: Int = 48,
    private val maxLimit: Int = 8,
) {
    data class Snapshot(
        val host: String,
        val limit: Int,
        val queued: Int,
        val running: Int,
        val deferred: Int,
        val cancelled: Int,
        val duplicates: Int,
        val completed: Int,
        val avgMs: Long,
        val fallbacks: Int,
        val cooldownLeftMs: Long,
    )

    private class Task(
        val key: Int,
        val block: suspend () -> Boolean,
        var priority: Int,
    )

    private val lock = Mutex()
    private val pending = PriorityQueue<Task>(compareBy<Task> { it.priority }.thenBy { it.key })
    private val running = HashMap<Int, Job>()
    private val deferred = mutableListOf<Task>()
    private val known = HashSet<Int>()
    private val governor = HostGovernors.of(host)

    @Volatile private var focus = focusProvider?.invoke() ?: 0
    private var cancelled = 0
    private var duplicates = 0
    private var completed = 0
    private var totalMs = 0L
    private var finished = false
    private var idleSignal = kotlinx.coroutines.CompletableDeferred<Unit>()
    private var focusJob: Job? = null
    private var settleJob: Job? = null
    private var lastStats: Snapshot? = null

    init {
        val provider = focusProvider
        if (provider != null) {
            focusJob = scope.launch {
                var last = focus
                while (true) {
                    delay(120)
                    val current = runCatching(provider).getOrDefault(last)
                    if (current != last) {
                        last = current
                        setFocus(current)
                    }
                }
            }
        }
    }

    /** 提交一页；(key 已存在时忽略，保证 single-flight)。队列满时挂起形成背压。 */
    suspend fun submit(key: Int, block: suspend () -> Boolean) {
        while (true) {
            val task = lock.withLock {
                if (known.contains(key)) {
                    duplicates++
                    return
                }
                if (pending.size + running.size + deferred.size >= capacity) {
                    return@withLock null
                }
                known.add(key)
                Task(key, block, priorityOf(key, focus, total))
            }
            if (task == null) {
                delay(15)
                continue
            }
            lock.withLock { pending.add(task) }
            pump()
            return
        }
    }

    /** 更新阅读位置：重排队列，把远离窗口的待抓页暂时取消，焦点稳定后再放回。 */
    suspend fun setFocus(newFocus: Int) {
        focus = newFocus
        lock.withLock {
            pending.forEach { it.priority = priorityOf(it.key, newFocus, total) }
            val iterator = pending.iterator()
            while (iterator.hasNext()) {
                val task = iterator.next()
                val distance = task.key - newFocus
                // 窗口外：已翻过的 10 页以前、还差 20 页以上的待抓页先让位给当前窗口
                if (distance < -10 || distance > 20) {
                    iterator.remove()
                    deferred.add(task)
                    cancelled++
                }
            }
        }
        settleJob?.cancel()
        settleJob = scope.launch {
            delay(600)
            val restored = lock.withLock {
                val list = deferred.toList()
                deferred.clear()
                list.forEach {
                    it.priority = priorityOf(it.key, focus, total) + 400
                    pending.add(it)
                }
                list.size
            }
            if (restored > 0) pump()
        }
        pump()
    }

    /** 等待所有提交过的页完成（含延迟放回的页）。 */
    suspend fun join() {
        while (true) {
            val waiting = lock.withLock {
                if (pending.isEmpty() && running.isEmpty() && deferred.isEmpty()) {
                    finished = true
                    if (!idleSignal.isCompleted) idleSignal.complete(Unit)
                    false
                } else true
            }
            if (!waiting) break
            delay(30)
        }
        focusJob?.cancel()
        settleJob?.cancel()
    }

    suspend fun snapshot(): Snapshot = lock.withLock {
        Snapshot(
            host = host,
            limit = governor.snapshot().limit,
            queued = pending.size,
            running = running.size,
            deferred = deferred.size,
            cancelled = cancelled,
            duplicates = duplicates,
            completed = completed,
            avgMs = if (completed > 0) totalMs / completed else 0,
            fallbacks = governor.snapshot().fallbacks,
            cooldownLeftMs = governor.snapshot().cooldownLeftMs,
        ).also { lastStats = it }
    }

    private suspend fun pump() {
        while (true) {
            val task = lock.withLock {
                if (pending.isEmpty() || running.size >= maxLimit) return
                pending.poll()
            }
            val job = scope.launch(start = CoroutineStart.LAZY) {
                val startedAt = System.nanoTime()
                var success = true
                governor.acquire()
                try {
                    success = task.block()
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    success = false
                } finally {
                    governor.release(success)
                }
                val elapsed = (System.nanoTime() - startedAt) / 1_000_000
                lock.withLock {
                    running.remove(task.key)
                    completed++
                    totalMs += elapsed
                }
                pump()
            }
            lock.withLock { running[task.key] = job }
            job.start()
        }
    }

    /** 当前快照（用于完成时打印一行日志）。 */
    fun statsOrNull(): Snapshot? = lastStats

    companion object {
        fun priorityOf(page: Int, focus: Int, total: Int): Int {
            // 当前正在看的这一页优先级最高：旧规则只给 focus+1..+5 留了窗口，
            // 快速连翻时「用户已经停在这一页」反而排在 +1..+5 后面，出现等当前页的情况。
            if (page == focus) return 0
            if (page in (focus + 1)..(focus + 5)) return 1 + page - focus
            if (page == total) return 6
            return 20 + page
        }
    }
}
