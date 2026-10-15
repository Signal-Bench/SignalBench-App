# Board controls in the app: a guide for UI work

For: L3nil (app/UI). Date: 2026-10-15. The wire-level spec is `docs/BLE_CONTROL_PROTOCOL.md`;
you shouldn't need it for UI work.

## 1. What changed on the board, and why

* **Every data packet now starts with battery % and two error bytes.** The old `53 42` ("SB")
  header is gone. Each notification on the data characteristic is now
  `[battery %] [FPGA errors] [MCU errors] 01 01 <transport>` followed by the same TLVs as before.
  So the app always knows the battery level and whether the board is unhappy, with no separate
  battery packet. If no data is flowing, no packets arrive (and so no battery updates either).
* **The phone can now send commands.** Commands go out on the characteristic the app already writes
  to (`...0012`). Answers come back on a **new** characteristic (`...0013`), so they never get
  mixed into the data. Old firmware doesn't have `...0013`; the app detects that and turns
  commands off.

## 2. What's new in the app code

| File | What it is |
|---|---|
| `data/tlv/StatusPacketDecoder.kt` | Decodes the new data packets (battery, error flags, TLVs). Already wired in. |
| `data/ble/BenchControlProtocol.kt` | Byte formats, status codes and their user-facing messages. You rarely touch it. |
| `data/ble/BenchController.kt` | The command API: `getInfo()`, `getStatus()`, `setMode()`, `setStreamEnabled()`, `setBaud()`, `getBaud()`, `powerOff()`. |
| `data/ble/BleManager.kt` | Small additions: subscribes to `...0013`, `controlReplies`, `hasControlChannel`, `sendCommand()`. |
| `ui/MainViewModel.kt` | New StateFlows and wrapper functions (below). The existing decode paths are unchanged. |

**StateFlows to observe** (all on `MainViewModel`):

| Flow | Type | Meaning |
|---|---|---|
| `batteryPercent` | `Int?` | From every data packet. `null` = unknown (no packets yet, or the gauge isn't available). |
| `fpgaErrors`, `mcuErrors` | `List<String>` | Readable names of error flags set right now. Empty = all good. |
| `hasControlChannel` | `Boolean` | The board's firmware accepts commands. `false` = hide all command controls. |
| `deviceInfo` | `DeviceInfo?` | Fetched automatically on connect. Its `can*` flags say which controls to show. |
| `boardStatus` | `BoardStatus?` | Set by `refreshBoardStatus()`: battery mV/mA, USB, charging, "looks off". |
| `lastCommandMessage` | `String?` | A ready-to-show sentence for the last command's outcome. Call `clearCommandMessage()` after you show it. |

**Functions to call** (fire-and-forget; the result lands in the flows above):
`refreshBoardInfo()` (runs by itself on connect; call again to re-read), `refreshBoardStatus()`,
`powerOffBoard()`, `setStreamEnabled(Boolean)`, `setUartBaud(channel, baud)`, `setBoardMode(transport)`.
Results that finish after the board has disconnected are dropped, and `lastCommandMessage` is
cleared on disconnect.

```kotlin
// In a Composable
val battery by viewModel.batteryPercent.collectAsState()
val info by viewModel.deviceInfo.collectAsState()
val message by viewModel.lastCommandMessage.collectAsState()
val snackbar = remember { SnackbarHostState() }

LaunchedEffect(message) {
    message?.let { snackbar.showSnackbar(it); viewModel.clearCommandMessage() }
}
Button(onClick = { viewModel.refreshBoardStatus() }, enabled = info?.canGetStatus == true) {
    Text("Refresh")
}
```

If you need to branch on the result yourself, call the controller directly. Every result has a
`.message` you can show:

```kotlin
viewModelScope.launch {
    when (val r = benchController.powerOff()) {
        is CommandResult.Ok      -> /* r.value is a PowerOffOutcome */ Unit
        is CommandResult.Refused -> /* board said no: r.status, e.g. Status.BUSY */ Unit
        is CommandResult.NoReply -> /* not connected, old firmware, or no answer in 2 s */ Unit
    }
}
```

## 3. Controls: suggested UI and what to do with each result

| Control | Suggested UI | User sees | Handling |
|---|---|---|---|
| Power off | Button + **confirmation dialog** ("Turn the board off?") | `TURNING_OFF`: "Board is turning off". `USB_KEEPS_ON`: "USB is keeping the board powered; it will look off". `ALREADY_OFF`: "Board already looks off" | On battery, **the BLE link drops 1-2 s later. That's expected**, so don't show it as an error (the app already goes back to the scanner on disconnect). With USB in, the board stays connected and data keeps flowing; only its LEDs go dark (same as a button tap). There's no "power on" over BLE: the user taps the board's button. `BUSY` = a power-off is already in progress. |
| Pause / resume stream | Toggle | "Stream paused" / "Stream resumed" | **A pause survives reconnecting** (the board remembers it; only the transport filter resets). So on connect read `deviceInfo.streamEnabled`, and if it's `false` show "Stream paused" with a **Resume** button, or the user just sees no data. |
| Show only one transport | Optional new filter control with an "All" choice (not wired yet) | "Showing CAN" etc. | See section 5. |
| UART baud (per channel 0..3) | Dropdown per channel | Today: "This board's firmware can't do that yet" | **Grey it out unless `deviceInfo.canSetBaud`.** Current FPGA builds can't change baud at runtime, so the board answers `NOT_SUPPORTED`. `getBaud(ch)` (when `canGetBaud`) reads the built-in baud for a read-only label. |
| Board status | Refresh button, or call on screen open | Battery %, voltage, charging, USB | `null` fields = the board doesn't know (show "-"). |

For results in general: `Refused(NOT_SUPPORTED)` means grey the control out. `NoReply` means
show the message and leave the control enabled (it was probably a radio glitch).

## 4. Hiding controls with GetInfo capability bits

The app sends `getInfo()` by itself when a board with the command channel connects, and stores
the result in `deviceInfo`. Show or enable a control only when:

```kotlin
hasControlChannel && info?.canPowerOff == true      // also canPauseStream, canSetMode,
                                                    // canSetBaud, canGetStatus, canGetBaud
```

`info.isSnifferBuild` is true on the real board (CAN/UART/DIO sniffers). `info.uartChannels` is 4
there and 0 otherwise, so hide the UART baud section when it's 0.

## 5. Transport filter (opt-in, not wired yet)

The existing dashboard picker (`selectProtocol(name)`) is **unchanged**. It still sends a one-byte
code that the new firmware ignores, so opening a protocol page does not filter anything. That's
deliberate: a filter set from a page would stay on after the user left it, silently stopping the
other transports, including background recordings.

If you want a filter, make it an explicit control and call `setBoardMode(...)`:

```kotlin
val info by viewModel.deviceInfo.collectAsState()
if (info?.isSnifferBuild == true && info?.canSetMode == true) {
    // Real board: a forwarding filter. CAN 3, UART 4, DIO 2 work; I2C/SPI answer "can't do that yet".
    FilterChip(selected = info?.mode == BenchControlProtocol.TRANSPORT_ALL,
        onClick = { viewModel.setBoardMode(BenchControlProtocol.TRANSPORT_ALL) }, label = { Text("All") })
    FilterChip(selected = info?.mode == BenchControlProtocol.TRANSPORT_CAN,
        onClick = { viewModel.setBoardMode(BenchControlProtocol.TRANSPORT_CAN) }, label = { Text("CAN") })
}
```

* **Show the filter state somewhere visible** while it isn't "All", and always offer "All".
  Each new connection starts on "All". `deviceInfo.mode` is only read on connect, so call
  `refreshBoardInfo()` after `setBoardMode` if you highlight the current choice from it.
* **Only offer "All" when `deviceInfo.isSnifferBuild` is true.** On the simulated (raw) build,
  SET_MODE switches the one running source instead, and "All" (`0xFF`) is rejected as out of range.
* Old-style one-byte writes (`0x00`..`0x04`, which is what a picker would send) get a reply with
  request id 0. `BenchController` ignores those, so use `setBoardMode`, not raw bytes, if you want
  feedback.

## 6. Battery % and error banner

* Battery: show `batteryPercent` as an icon with a number in the top bar. If it's `null`, show
  a "?" or hide it. Warn at 15% or below. It only updates while data is flowing; tap Refresh
  (`refreshBoardStatus()`) for a reading when the stream is paused.
* Errors: when `fpgaErrors` or `mcuErrors` isn't empty, show a slim amber banner such as
  "Board reports: SPI-link CRC mismatch" with the full list on tap. Some flags stay set until
  the stream restarts, even after the problem has cleared, so a "sticky" banner is accurate, not
  a bug. "Battery gauge unavailable" goes with `batteryPercent == null`, so it doesn't need its
  own alarm.

## 7. Testing with nRF Connect (no app changes needed)

1. Connect to `BenchTop`, open service `...0010`.
2. On `...0013` (Reply), tap the triple-arrow to enable notifications. On `...0011` (Data) too
   if you want to see packets.
3. Write hex to `...0012` (Command):
   * `0601`: GET_STATUS. The reply is like `86 01 00 39 2C 0F ...`, where `39` = 57%.
   * `0102`: GET_INFO. The 6th byte of the reply is the capability bits.
   * `020303`: show CAN only. `0204FF`: show everything again.
   * `040500 00C20100`: set UART0 to 115200. Today the reply ends `04` (= not supported).
   * `0706A5`: power off (really does it).
4. The 2nd byte you write (the request id) comes back as the 2nd byte of the reply. Use a new
   id each time.

## 8. Known limitations

* `BleManager`'s GATT queue (`enqueueOperation` / `completeOperation`) isn't thread-safe: it is
  called from both the BLE callback thread and the app's coroutines, so two operations can very
  occasionally start at once. That's the existing code, not changed here.

## 9. Please don't change

* The byte layouts, opcodes, status codes and UUIDs in `BenchControlProtocol.kt` and `BleManager.kt`.
  They must match the firmware. Ask Charles if something looks wrong.
* The decode order in `MainViewModel.processRawData` (new status packets first, then SB frames,
  then raw TLVs), and the 2 s timeout, request-id counter and mutex in `BenchController`.
* The GATT operation queue in `BleManager` (the second notification subscription relies on it).
* Message strings are fine to reword: they live in `BenchControlProtocol.Status` /
  `PowerOffOutcome` and `BenchController`.

Unit tests for the new code: `BenchControlProtocolTest`, `BenchControllerTest`,
`StatusPacketDecoderTest` (pure JVM, run with `./gradlew testDebugUnitTest`).
