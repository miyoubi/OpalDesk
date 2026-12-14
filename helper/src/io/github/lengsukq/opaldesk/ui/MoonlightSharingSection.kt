package io.github.lengsukq.opaldesk.ui

import android.widget.Toast
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.MoonlightHostState
import io.github.lengsukq.opaldesk.readMoonlightHostState
import io.github.lengsukq.opaldesk.moonlightCommand
import io.github.lengsukq.opaldesk.cast.OpalPeerCastMutex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Android device sends only. This entry is hidden in non-preview distributions. */
@Composable
internal fun MoonlightSharingSection(connected:Boolean,isZh:Boolean,showDiagnostics:Boolean=true){
    val ctx=LocalContext.current
    val onPhone=LocalView.current.display?.displayId==Display.DEFAULT_DISPLAY
    val scope=rememberCoroutineScope()
    var state by remember { mutableStateOf(MoonlightHostState()) }
    var busy by remember { mutableStateOf(false) }
    val role by OpalPeerCastMutex.roleFlow.collectAsState()
    LaunchedEffect(connected){
        if(!connected){state=MoonlightHostState();return@LaunchedEffect}
        while(true){
            val latest=withContext(Dispatchers.IO){BridgeClient.readMoonlightHostState()}
            if(!busy)state=latest
            delay(if(latest.enabled)1000 else 3000)
        }
    }
    if(!state.available){
        OpalText(text=if(isZh)"The Moonlight service is temporarily unavailable. Please confirm that the plug-in is installed and the engine is connected; restart the engine if necessary."
            else "Moonlight unavailable. Confirm the plugin is installed and engine connected; restart the engine if needed.",
            fontSize=12.sp,color=OpalPalette.TextMuted)
        return
    }
    fun command(op:Int,id:String="",pin:String=""){
        if(busy)return
        busy=true
        scope.launch {
            try{
                val result=withContext(Dispatchers.IO){BridgeClient.moonlightCommand(op,id,pin)}
                state=withContext(Dispatchers.IO){BridgeClient.readMoonlightHostState()}
                if(result.isNotEmpty()){
                    val message=when(result){
                        "lan_unavailable"->if(isZh)"Please connect Wi-Fi or LAN cable" else "Connect to a local Wi-Fi or Ethernet network"
                        "plugin_unavailable"->if(isZh)"Moonlight plug-in is not installed or unavailable, please check the plug-in center" else "Moonlight plugin unavailable; check the plugin center"
                        "session_busy"->if(isZh)"Please end other screen casting sessions first" else "End the other casting session first"
                        "expired"->if(isZh)"Pairing request has expired, please try again" else "Pairing expired; try again"
                        else->if(isZh)"Operation failed, please check the engine, LAN and logs" else "Operation failed; check engine, LAN and logs"
                    }
                    Toast.makeText(ctx,message,Toast.LENGTH_LONG).show()
                }
            }finally{busy=false}
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .background(OpalPalette.ChipFill).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        OpalSwitchRow(title=if(isZh)"Moonlight screen casting (experimental)" else "Moonlight streaming (experimental)",
            subtitle=if(isZh)"Send native DeX desktop to Moonlight client, LAN only" else "Send this DeX desktop to Moonlight clients on the LAN",
            checked=state.enabled,enabled=connected&&onPhone&&!busy&&(!role.isReceiving||state.enabled),
            onCheckedChange={enabled->if(!enabled||!OpalPeerCastMutex.isReceivingActive)command(if(enabled)1 else 2)})
        if(!state.enabled)OpalText(text=if(isZh)"Ordinary wireless screen mirroring will not activate the Moonlight service, please enable it separately here."
            else "Regular Wi-Fi casting does not start Moonlight. Enable it here separately.",
            fontSize=11.sp,color=OpalPalette.TextMuted)
        if(!onPhone)OpalText(text=if(isZh)"Please enable the service and approve pairing on the home screen of your phone." else "Enable and approve pairing on the phone screen.",
            fontSize=11.sp,color=OpalPalette.TextMuted)
        if(state.enabled){
            OpalText(text=if(state.playing){if(isZh)"Mirroring is connected" else "Streaming"}else if(state.active){
                if(isZh)"Establishing desktop session" else "Starting desktop session"
            }else{if(isZh)"Waiting for Moonlight to connect" else "Waiting for Moonlight"},
                fontSize=12.sp,color=OpalPalette.TextSecondary)
            OpalText(text=state.address, fontSize=15.sp)
            if(showDiagnostics) state.stats?.let{s->
                if(s.width>0&&s.height>0)OpalText(text="${s.width}×${s.height} @ ${s.fps} Hz · ${s.dpi} DPI",
                    fontSize=12.sp,color=OpalPalette.TextSecondary)
                OpalText(text=if(isZh)"Average sent ${s.avgFps.toInt()} FPS · ${s.wireKbps.toInt()} kbps · Encoding target ${s.encoderKbps} kbps"
                    else "Avg sent ${s.avgFps.toInt()} FPS · ${s.wireKbps.toInt()} kbps · Encoder target ${s.encoderKbps} kbps",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Encoding ${s.audioBackend} · Wi-Fi Lock ${if(s.wifiLatencyLockHeld)"持有" else "未持有"} · Hardware clock ${s.audioCaptureClockPpm}ppm (${s.audioCaptureClockObservations} times)"
                    else "Codec ${s.audioBackend} · Wi-Fi lock ${s.wifiLatencyLockHeld} · HW clock ${s.audioCaptureClockPpm}ppm (${s.audioCaptureClockObservations})",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Collect maximum ${s.audioCaptureMaxUs}μs · Encode mean ${s.audioEncodeAvgUs}μs · Send mean/max ${s.audioWireAvgUs}/${s.audioWireMaxUs}μs · Queue maximum ${s.audioQueueMaxUs}μs"
                    else "Capture max ${s.audioCaptureMaxUs}us · Encode avg ${s.audioEncodeAvgUs}us · Wire avg/max ${s.audioWireAvgUs}/${s.audioWireMaxUs}us · Queue max ${s.audioQueueMaxUs}us",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Audio ${s.audioPacketsPerSecond.toInt()} packets/second · Maximum interval ${s.audioMaxSendGapMs}ms · Maximum encoding time ${s.audioMaxEncodeMs}ms"
                    else "Audio ${s.audioPacketsPerSecond.toInt()} packets/s · Max gap ${s.audioMaxSendGapMs}ms · Max encode ${s.audioMaxEncodeMs}ms",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Coding buffer ${s.audioEncodedBufferedMs}ms · Coding underrun ${s.audioEncoderStarvations} · Clock correction ${s.audioClockCorrectedSamples} sampling"
                    else "Encoded buffer ${s.audioEncodedBufferedMs}ms · Encoder starvation ${s.audioEncoderStarvations} · Clock correction ${s.audioClockCorrectedSamples} samples",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Audio interval exceeding 10/20/40ms: ${s.audioGapsOver10Ms}/${s.audioGapsOver20Ms}/${s.audioGapsOver40Ms}"
                    else "Audio gaps >10/20/40ms: ${s.audioGapsOver10Ms}/${s.audioGapsOver20Ms}/${s.audioGapsOver40Ms}",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Audio buffer ${s.audioBufferedMs}ms · Underrun ${s.audioUnderflows} · Late ${s.audioLatePackets} · Dropped frame ${s.audioDroppedFrames} · Silent frame ${s.audioSilentFrames}"
                    else "Audio buffer ${s.audioBufferedMs}ms · Underruns ${s.audioUnderflows} · Late ${s.audioLatePackets} · Dropped ${s.audioDroppedFrames} · Silent ${s.audioSilentFrames}",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
                OpalText(text=if(isZh)"Drop frame ${s.droppedFrames} · FEC report ${s.fecReports} · ${if(s.audioCaptureActive)"音频采集" else "静音降级"}"
                    else "Dropped ${s.droppedFrames} · FEC reports ${s.fecReports} · ${if(s.audioCaptureActive)"Audio capture" else "Silent fallback"}",
                    fontSize=11.sp,color=OpalPalette.TextMuted)
            }
            OpalText(text=if(isZh)"Add this IP in Moonlight and select OpalDesk DeX. When connecting for the first time, enter the four-digit PIN displayed on the client into your phone."
                else "Add this IP in Moonlight and select OpalDesk DeX. Enter the client's four-digit PIN on the phone.",
                fontSize=11.sp,color=OpalPalette.TextMuted)
            OpalText(text=if(state.discovered){if(isZh)"LAN automatically discovers that it has been registered" else "LAN discovery registered"}
                else {if(isZh)"Auto-discovery is not ready yet, please manually add the above IP in Moonlight and confirm that both ends are on the same LAN." else "Discovery pending; add the IP above manually and ensure both devices are on the same LAN."},
                fontSize=11.sp,color=OpalPalette.TextMuted)
            OpalText(text=if(isZh)"Closed beta: Resolution and encoding depend on device capabilities. Audio, video and control messages are encrypted; only used on trusted networks."
                else "Preview: resolution and codec depend on device capabilities. Encrypted video, audio and control; use trusted LANs.",
                fontSize=11.sp,color=OpalPalette.TextMuted)
            if(state.active&&onPhone)OpalButton(label=if(isZh)"Disconnect session" else "Disconnect",enabled=!busy,compact=true,filled=false,onClick={command(5)})
            state.pending?.let{request->
                var pin by remember(request.id){mutableStateOf("")}
                OpalText(text=if(isZh)"Pairing request · ${request.peer}" else "Pairing request · ${request.peer}",fontSize=13.sp)
                OpalText(text=request.fingerprint.take(16),fontSize=11.sp,color=OpalPalette.TextMuted)
                if(onPhone){
                    OpalTextInput(value=pin,onValueChange={pin=it.filter{c->c in '0'..'9'}.take(4)},
                        placeholder=if(isZh)"Enter the 4-digit PIN displayed by Moonlight" else "Moonlight 4-digit PIN",
                        modifier=Modifier.fillMaxWidth(),password=true)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        OpalButton(label=if(isZh)"reject" else "Reject",compact=true,filled=false,enabled=!busy,
                            onClick={pin="";command(4,request.id)})
                        OpalButton(label=if(isZh)"Pair and trust" else "Pair & trust",compact=true,enabled=pin.length==4&&!busy,
                            onClick={val code=pin;pin="";command(3,request.id,code)})
                    }
                }
            }
            if(state.pins.isNotEmpty()){
                OpalText(text=if(isZh)"Trusted device" else "Trusted clients",fontSize=12.sp,color=OpalPalette.TextSecondary)
                state.pins.forEach{fingerprint->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        OpalText(text=fingerprint.take(16),fontSize=12.sp)
                        if(onPhone)OpalButton(label=if(isZh)"revoke trust" else "Revoke",compact=true,filled=false,
                            enabled=!busy,onClick={command(6,fingerprint)})
                    }
                }
            }
        }
    }
}
