# ONVIF Camera Kotlin
Kotlin Multiplatform library for ONVIF cameras on Android, the JVM and iOS: WS-Discovery on the
local network, device information, media profiles, and stream and snapshot URIs.

Install with Gradle (must have mavenCentral in repositories):

```kotlin
implementation("com.seanproctor:onvifcamera:<VERSION>")
```

The latest version is on [Maven Central](https://central.sonatype.com/artifact/com.seanproctor/onvifcamera).
The library is written with coroutines: every call to a camera is a `suspend` function, and
discovery is a `Flow`. Android needs API 24 or higher.

The HTTP engine comes with it (Ktor's `ktor-client-engine-defaults`: OkHttp on the JVM and on
Android, Darwin on iOS), so there is nothing else to add. Ktor's client API comes with it too,
for passing in your own `HttpClient` (see below).

### iOS: Info.plist and entitlement

iOS asks the user before an app talks to the local network, and a camera is on it, so the app's
`Info.plist` needs `NSLocalNetworkUsageDescription`: the text of that prompt. Until the user
allows it, requests to cameras and discovery fail.

Cameras speak plain HTTP, which App Transport Security restricts. Allow it for local-network
hosts with `NSAllowsLocalNetworking` under `NSAppTransportSecurity`; a camera reached by a public
DNS name needs an ATS exception for that domain.

Discovery sends a multicast probe, and on a device iOS allows that only to apps holding the
`com.apple.developer.networking.multicast` entitlement, which Apple grants on request. Without it
the probe cannot be sent and the discovery flow fails with an `IOException`. The simulator runs on
the Mac's network stack and does not enforce the entitlement, so discovery works there without it.
Everything else works without the entitlement: connect with an address the user enters.

## Discover cameras on the local network

```kotlin
import com.seanproctor.onvifcamera.DiscoveredOnvifDevice
import com.seanproctor.onvifcamera.network.OnvifDiscoveryManager
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

val discovery = OnvifDiscoveryManager()
// On Android: OnvifDiscoveryManager(context), which needs the Context for the multicast lock.
// On iOS the app needs the multicast entitlement on a device; see above.

// The flow is cold. Collecting it opens a socket, sends the WS-Discovery probe on the
// SOAP-over-UDP retransmission schedule and keeps listening until the collector is
// cancelled. It starts with an empty list; each later emission is every device found so
// far, in the order they answered.
var cameras = emptyList<DiscoveredOnvifDevice>()
withTimeoutOrNull(5.seconds) {
    discovery.discoverDevices()
        .catch { e -> println("Discovery failed: $e") }   // the socket could not be opened or read
        .collect { devices -> cameras = devices }
}
```

The flow never completes on its own, because cameras answer whenever they like. Bound a run with
a timeout as above, or cancel the collecting coroutine when the user leaves the screen.

Each `DiscoveredOnvifDevice` also carries the camera's `id` (stable across reboots and address
changes), its WS-Discovery `types`, and its `scopes`, the URIs that hold its name, location and
hardware.

Each `DiscoveredOnvifDevice` lists candidate `addresses` for the device service. Cameras
sometimes advertise a stale address, so the URL on the address the reply actually came from is
listed first; `OnvifDevice.isReachableEndpoint(url)` checks one without credentials.

On Android the library's manifest already declares `CHANGE_WIFI_MULTICAST_STATE` and `INTERNET`.
An app that targets Android 17 (API 37) or higher must also declare
`android.permission.ACCESS_LOCAL_NETWORK` in its own manifest and request it at runtime before
collecting the flow: Android 17 blocks local-network UDP for those apps until the user grants it,
and discovery then fails with an `IOException`. The library does not declare that permission
itself, because Android grants local-network access implicitly to apps targeting API 36 or lower
and advises against declaring it there. The demo's `MainActivity` shows the request.

## Connect to a camera and read its information

```kotlin
import com.seanproctor.onvifcamera.OnvifDevice

// A discovered camera's first address, or one the user typed in.
val url = cameras.firstOrNull()?.addresses?.firstOrNull()
    ?: "http://IP_ADDRESS:PORT/onvif/device_service"

OnvifDevice.requestDevice(url, "login", "pwd").use { device ->
    val info = device.getDeviceInformation()
    println("${info.manufacturer} ${info.model}, firmware ${info.firmwareVersion}")
    // ... profiles, stream and snapshot URIs: see below
}
```

Leave the credentials out for a camera that does not require them. The device holds one HTTP
client for all its requests; `close()` it (or wrap it in `use { }`, as above) when done.

`requestDevice` also takes two optional arguments:

```kotlin
import com.seanproctor.onvifcamera.OnvifLogger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout

// The library has no logger of its own. Pass one to see its requests and errors; it is also
// handed to Ktor's logging.
val logger = object : OnvifLogger {
    override fun debug(message: String) = println(message)
    override fun error(message: String, e: Throwable?) = println("$message: $e")
}

// For timeouts, proxies or TLS, pass your own Ktor HttpClient. The library works with a
// configuration of it and never closes it.
val client = HttpClient { install(HttpTimeout) { requestTimeoutMillis = 10_000 } }

val device = OnvifDevice.requestDevice(url, "login", "pwd", logger = logger, httpClient = client)
```

`OnvifDiscoveryManager` takes the same `logger`.

Two calls need no device handle and send no credentials: `OnvifDevice.isReachableEndpoint(url)`
says whether an ONVIF device service answers at `url`, and `OnvifDevice.getHostname(url)` asks
the camera for its hostname, which some cameras answer without authentication. Both take the
same optional `logger` and `httpClient`.

Credentials travel the way the ONVIF Core Specification asks: a WS-Security UsernameToken
(password digest, fresh nonce, timestamp in the camera's own time, learnt from
`GetSystemDateAndTime` at connect) in every request's SOAP header, so one round trip per call.
A camera that authenticates at the HTTP layer instead is answered with HTTP Digest, or Basic if
that is what it asks for. The password itself is never sent.

The services the camera advertises decide how profiles and URIs are fetched: Media2
(`ver20/media`) when it offers that, Media1 (`ver10/media`) otherwise. A camera offering
neither still connects, but `getProfiles`, `getStreamURI` and `getSnapshotURI` throw
`OnvifServiceUnavailable`.

## Retrieve the stream and snapshot URIs

```kotlin
import com.seanproctor.onvifcamera.OnvifFault

val profiles = device.getProfiles()

// Any profile with a video encoder can be asked for a stream URI. `encoding` is the codec as
// the camera spells it (H264, H265, JPEG, ...), and `width` and `height` its resolution; all
// three are null for an audio-only profile, so a device may have no profile to stream from.
// Here, the highest-resolution one.
val profile = profiles
    .filter { it.encoding != null }
    .maxByOrNull { (it.width ?: 0) * (it.height ?: 0) }
    ?: error("The device has no video profile")

// An RTSP URI, with the host rewritten to the one you connected to (cameras sometimes report
// an internal address). Hand it to a player along with the credentials.
val streamUri = device.getStreamURI(profile)

// Snapshots are JPEG whatever the profile's codec. Whether the camera offers one at all is
// the camera's answer: a device without snapshot support replies with a SOAP fault.
val snapshotUri = try {
    device.getSnapshotURI(profile)
} catch (e: OnvifFault) {
    null
}

// The snapshot itself is a plain HTTP resource behind the camera's HTTP Digest, not a SOAP
// operation. Fetch it through the device so the same credentials answer the challenge; every
// call is a fresh frame, so keep the URI and poll with it.
val jpeg: ByteArray? = snapshotUri?.let { device.getSnapshot(it) }

// For a single frame, device.getSnapshot(profile) asks for the URI and fetches it in one call.
```

## Errors

Every failure the library raises about a device is an `OnvifException`:

| Exception | Meaning |
|---|---|
| `OnvifUnauthorized` | The camera answered 401, or with a SOAP fault whose subcode is `NotAuthorized`: credentials missing or wrong |
| `OnvifForbidden` | The camera answered 403: credentials right, operation not permitted |
| `OnvifFault` | The camera rejected the operation with any other SOAP fault; `code`, `subcodes`, `reason` and `detail` say why |
| `OnvifInvalidResponse` | Any other non-2xx status without a fault; a 2xx body that is not the reply asked for (an HTML login page, say); or a `getSnapshot` 2xx whose body is not an image |
| `OnvifServiceUnavailable` | The camera does not offer the service an operation needs; `namespace` says which. For the media operations it means neither Media2 nor Media1 is offered |

Network failures surface as the platform's `IOException`.

## Demo app

The `demo` module is a Compose Multiplatform sample that discovers cameras, connects to one, and
shows its information, a snapshot and the live stream. It runs on:

- **Desktop:** `./gradlew :demo:run`. Streams play through FFmpeg.
- **Android:** `./gradlew :androidDemo:installDebug` installs it on a connected device. Streams
  play through Media3/ExoPlayer.
- **iOS:** open `iosDemo/iosDemo.xcodeproj` in Xcode on a Mac and run the `iosDemo` scheme.
  Streams play through VLCKit. See [iosDemo/README.md](iosDemo/README.md) for running on a
  device and for discovery's multicast entitlement.

## References

http://www.onvif.org/ver10/device/wsdl/devicemgmt.wsdl
