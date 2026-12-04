package com.doujiao.remote.account

internal data class AccountGrant(val id: String, val controllerKey: String, val targetKey: String, val permission: String) {
    fun allows(controller: String, target: String, requested: String): Boolean =
        controllerKey == controller && targetKey == target && permission in setOf("view","control") &&
            (requested == "view" || requested == "control" && permission == "control")
}
internal class OpenLease(val id: String, val expiresAt: Long)
internal data class LeaseStatus(val grantId: String, val controllerKey: String, val targetKey: String,
                                val permission: String, val sessionId: String, val expiresAt: Long)

internal fun AccountApi.grants(token: String): List<AccountGrant> = call("grants", token)["grants"].asJsonArray.map {
    val g = it.asJsonObject
    AccountGrant(g["grantId"].asString,g["controllerKey"].asString,g["targetKey"].asString,g["permission"].asString)
}
internal fun AccountApi.openLease(token: String, grantId: String, sessionId: String, permission: String): OpenLease {
    val r = call("leases", token, json("grantId" to grantId,"sessionId" to sessionId,"permission" to permission))
    return OpenLease(r["leaseId"].asString, r["expiresAt"].asLong)
}
internal fun AccountApi.checkLease(token: String, leaseId: String, sessionId: String): LeaseStatus {
    val r = call("leases/check",token,json("leaseId" to leaseId, "sessionId" to sessionId))
    return LeaseStatus(r["grantId"].asString,r["controllerKey"].asString,r["targetKey"].asString,
        r["permission"].asString,r["sessionId"].asString,r["expiresAt"].asLong)
}
internal fun AccountApi.endLease(token: String, leaseId: String) { call("leases/end",token,json("leaseId" to leaseId)) }

internal enum class LeaseFailure {
    Deadline, CheckUnavailable, BindingChanged, SessionEnded;

    fun message(waitingForDesktop: Boolean): String = when (this) {
        BindingChanged -> "本次会话与设备授权不匹配，连接已关闭"
        CheckUnavailable -> if (waitingForDesktop) "电脑尚未应答，无法重新验证本次连接，请检查两端网络后重试"
            else "无法重新验证本次连接，协助已停止，请检查两端网络"
        Deadline -> if (waitingForDesktop) "电脑未应答，本次连接已超时。请确认电脑已解锁并保持信令在线"
            else "本次连接的授权核验已超时，协助已停止"
        SessionEnded -> if (waitingForDesktop) "电脑尚未应答，本次免确认连接已结束。请检查电脑状态后重试"
            else "本次免确认连接已结束，请刷新设备列表查看当前授权"
    }
}

/** Main-thread state. An outstanding HTTP request cannot suspend the separate expiry timer. */
internal class LeaseGuard(
    private val grant: AccountGrant, private val session: String, private val requested: String,
    private val wall: () -> Long, private val elapsed: () -> Long,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
    private val check: ((LeaseStatus?) -> Unit) -> Unit,
    private val denied: (LeaseFailure) -> Unit, private val verified: () -> Unit
) {
    private var closed = false
    private var foreground = true
    private var verifiedForeground = false
    private var expiry = 0L
    private var version = 0
    private var cancelExpiry: (() -> Unit)? = null
    private var cancelPoll: (() -> Unit)? = null
    val allowsMedia get() = !closed && foreground && verifiedForeground && elapsed() < expiry
    fun start(status: LeaseStatus, requestedAt: Long = elapsed()) = accept(status, requestedAt)
    private fun accept(status: LeaseStatus?, requestedAt: Long) {
        if (closed) return
        val now = elapsed()
        if (expiry != 0L && now >= expiry) return fail(LeaseFailure.Deadline)
        if (status == null) return fail(LeaseFailure.CheckUnavailable)
        if (status.grantId != grant.id ||
            status.sessionId != session || status.controllerKey != grant.controllerKey || status.targetKey != grant.targetKey ||
            status.permission != requested || !grant.allows(status.controllerKey,status.targetKey,requested)) return fail(LeaseFailure.BindingChanged)
        // A delayed response may already be stale. Charge transit time to the monotonic budget.
        val ttl = minOf(status.expiresAt - wall(), 25_000L - (now - requestedAt))
        if (ttl <= 0) return fail(LeaseFailure.Deadline)
        expiry = now + ttl
        cancelExpiry?.invoke()
        cancelExpiry = schedule(ttl) { if (!closed && elapsed() >= expiry) fail(LeaseFailure.Deadline) }
        cancelPoll?.invoke()
        cancelPoll = schedule(minOf(7_000L,(ttl / 2).coerceAtLeast(250))) { checkNow() }
        if (foreground && !verifiedForeground) { verifiedForeground = true; verified() }
    }
    private fun checkNow() {
        if (closed) return
        if (elapsed() >= expiry) return fail(LeaseFailure.Deadline)
        cancelPoll?.invoke(); cancelPoll = null
        val current = ++version
        val requestedAt = elapsed()
        check { status -> if (!closed && version == current) accept(status, requestedAt) }
    }
    fun background() { foreground = false; verifiedForeground = false }
    fun foreground() {
        if (closed || foreground) return
        foreground = true
        checkNow()
    }
    private fun fail(reason: LeaseFailure) { if (!closed) { close(); denied(reason) } }
    fun close() {
        closed = true
        verifiedForeground = false
        ++version
        cancelExpiry?.invoke(); cancelPoll?.invoke()
        cancelExpiry = null; cancelPoll = null
    }
}
