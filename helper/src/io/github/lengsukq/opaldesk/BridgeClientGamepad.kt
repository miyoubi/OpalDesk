package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

internal fun BridgeClient.setGamepadSuspendedAsync(suspended: Boolean) {
    ioExec.execute {
        val svc = getService() ?: return@execute
        runCatching {
            transact(svc, BridgeProtocol.Tx.SET_GAMEPAD_SUSPENDED, false,
                { it.writeInt(if (suspended) 1 else 0) }) { it.readInt() != 0 }
        }
    }
}

internal fun BridgeClient.fetchGamepadState(): String = getService()?.let { svc ->
    runCatching {
        transact(svc, BridgeProtocol.Tx.GET_GAMEPAD_STATE, false, { }) { it.readString().orEmpty() }
    }.getOrDefault("{}")
} ?: "{}"

/** Pushes one app's gamepad mapping to the daemon's privileged input engine. */
internal fun BridgeClient.pushGamepadGyroAsync(dx: Float, dy: Float) {
    if (dx == 0f && dy == 0f) return
    ioExec.execute {
        val svc = getService() ?: return@execute
        runCatching {
            transact(
                svc,
                BridgeProtocol.Tx.GAMEPAD_GYRO,
                oneway = true,
                writeArgs = { data -> data.writeFloat(dx); data.writeFloat(dy) },
            ) { }
        }
    }
}

internal fun BridgeClient.setGamepadMappingAsync(packageName: String, payload: String) {
    ioExec.execute {
        val svc = getService() ?: run {
            io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.w("Gamepad", "push skipped: no binder for $packageName")
            return@execute
        }
        io.github.lengsukq.opaldesk.diagnostics.OpalLogStore.i("Gamepad", "push $packageName ${payload.length}B")
        runCatching {
            transact(
                svc,
                BridgeProtocol.Tx.SET_GAMEPAD_MAPPING,
                oneway = false,
                writeArgs = { data ->
                    data.writeString(packageName)
                    data.writeString(payload)
                },
            ) { it.readInt() != 0 }
        }
    }
}
