package io.github.lengsukq.opaldesk

import io.github.lengsukq.opaldesk.protocol.BridgeProtocol

/** Pushes one app's gamepad mapping to the daemon's privileged input engine. */
internal fun BridgeClient.setGamepadMappingAsync(packageName: String, payload: String) {
    ioExec.execute {
        val svc = getService() ?: return@execute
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
