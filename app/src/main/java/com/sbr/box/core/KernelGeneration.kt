package com.sbr.box.core

import org.json.JSONObject

/**
 * Kernel service generation (netlab-core 8748389): each
 * kernel start claims a monotonic generation, exposed in
 * the `service.start` / `service.reload` / `service.stop`
 * results and in `service.status`. The host tags its VPN
 * lifecycle reports with the generation they belong to
 * (`service.setVpnLifecycle` optional `generation` param)
 * and the kernel ignores late reports from older
 * generations instead of letting them flip the protect
 * gate of a newer service.
 *
 * Compatibility: the pinned kernel (6607ad6) predates the
 * interface -- start/reload/stop return no generation,
 * status has no `generation` field, and setVpnLifecycle
 * rejects the unknown `generation` param. Everything here
 * degrades to the legacy untagged report (generation 0,
 * which the new kernel also still applies) instead of
 * failing: unknown generation parses as 0, and a tagged
 * report rejected as unknown-param is retried untagged
 * once and never tagged again in this process.
 *
 * Pure logic, split from [SingBoxNative] so it is
 * unit-testable without the native library.
 */

/**
 * Extract a kernel generation from a hub result: an object
 * carrying `generation` (start/reload/stop result, parsed
 * status), a JSON string of the same (raw status), or a
 * bare number. Anything else -- null/void result from an
 * old kernel, missing field, non-positive value, garbage
 * -- is 0 = unknown, reported untagged.
 */
internal fun parseKernelGeneration(result: Any?): Long {
    val value = when (result) {
        is JSONObject -> if (result.has("generation") && !result.isNull("generation")) {
            result.optLong("generation", 0L)
        } else {
            0L
        }
        is String -> runCatching { parseKernelGeneration(JSONObject(result)) }
            .getOrDefault(0L)
        is Number -> result.toLong()
        else -> 0L
    }
    return if (value > 0L) value else 0L
}

/**
 * Whether [error] is the old kernel rejecting the
 * `generation` param it does not know yet
 * ("unknown param generation for method
 * service.setVpnLifecycle (allowed: ...)"). Only this
 * exact rejection may fall back to an untagged retry:
 * retrying any other failure untagged could apply a
 * stale-generation report the tagged form would have
 * had ignored.
 */
internal fun isUnknownGenerationParam(error: Throwable?): Boolean =
    error?.message?.contains("unknown param generation") == true

/**
 * Per-server kernel generation state. One tracker per
 * CommandServer, so a generation is never borrowed across
 * client generations: reports scoped to a server carry
 * that server's kernel generation or go untagged.
 *
 * [beginTransition] clears the known generation when a
 * start/reload begins: reports issued while the native
 * call is in flight (openTun RUNNING/STARTING, a stop
 * intent's STOPPING) cannot know the generation the
 * kernel is about to claim, and tagging them with the
 * previous one would get them ignored as late
 * old-generation reports once the new claim lands.
 * Untagged they still apply (the legacy path). The new
 * generation is captured from the start/reload result
 * ([finishTransition]), the post-start status probe and
 * later status reads ([noteFromStatus]), and the stop
 * result ([noteFromStop]). Status notes are only accepted
 * outside a transition, so a status poll racing a reload
 * cannot resurrect the previous generation into the
 * window above; notes never move the value backwards.
 */
internal class KernelGenerationTracker {
    private val lock = Any()
    private var known: Long = 0L
    private var inTransition: Boolean = false

    /** Generation to tag this server's reports with; 0 = untagged. */
    fun current(): Long = synchronized(lock) { known }

    fun beginTransition() {
        synchronized(lock) {
            known = 0L
            inTransition = true
        }
    }

    /**
     * Capture the start/reload result generation (0 on an
     * old kernel: status notes may still fill it in) and
     * reopen status capture.
     */
    fun finishTransition(generation: Long) {
        synchronized(lock) {
            inTransition = false
            if (generation > known) known = generation
        }
    }

    /** Capture from a `service.status` read; ignored mid-transition. */
    fun noteFromStatus(generation: Long) {
        synchronized(lock) {
            if (!inTransition && generation > known) known = generation
        }
    }

    /**
     * Capture from the stop result, so the teardown STOPPED
     * report stays tagged even if the start result/status
     * never yielded a generation. Kept after close: the
     * server object is discarded, and its final report is
     * issued after destroy.
     */
    fun noteFromStop(generation: Long) {
        synchronized(lock) {
            if (generation > known) known = generation
        }
    }
}

/**
 * Sends VPN lifecycle reports, tagging with the kernel
 * generation when known and degrading to the legacy
 * untagged form on a kernel that predates the param.
 * [send] receives the generation to put on the wire
 * (0 = omit the param). A tagged send rejected as
 * unknown-param is retried untagged once and tagging is
 * disabled for the rest of the process (the loaded kernel
 * does not change under us); any other failure propagates
 * to the caller, which logs it -- never silently retried
 * untagged, so a stale report cannot sneak past the
 * kernel's generation check through the fallback.
 */
internal class VpnLifecycleReporter(
    private val send: (handle: Long, state: Int, routesWithdrawn: Boolean, generation: Long) -> Unit,
) {
    @Volatile
    private var generationUnsupported: Boolean = false

    fun report(handle: Long, state: Int, routesWithdrawn: Boolean, generation: Long) {
        if (generation <= 0L || generationUnsupported) {
            send(handle, state, routesWithdrawn, 0L)
            return
        }
        try {
            send(handle, state, routesWithdrawn, generation)
        } catch (error: Exception) {
            if (!isUnknownGenerationParam(error)) throw error
            generationUnsupported = true
            send(handle, state, routesWithdrawn, 0L)
        }
    }
}
