package app.yosei.pad.crypto

import app.yosei.pad.input.AppShortcuts
import app.yosei.pad.media.HevcVideoDecoder
import app.yosei.pad.protocol.YoseiWire
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CryptoProtocolTest {

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun rfc7748_x25519_testVector1() {
        val scalar = hexToBytes("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4")
        val uCoord = hexToBytes("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")
        val expected = hexToBytes("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552")
        assertArrayEquals(expected, Curve25519.scalarMult(scalar, uCoord))
    }

    @Test
    fun rfc7748_x25519_diffieHellman() {
        val alicePriv = hexToBytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val alicePubExpected = hexToBytes("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
        val bobPriv = hexToBytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val bobPubExpected = hexToBytes("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        val sharedExpected = hexToBytes("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")

        assertArrayEquals(alicePubExpected, Curve25519.publicKey(alicePriv))
        assertArrayEquals(bobPubExpected, Curve25519.publicKey(bobPriv))
        assertArrayEquals(sharedExpected, Curve25519.scalarMult(alicePriv, bobPubExpected))
        assertArrayEquals(sharedExpected, Curve25519.scalarMult(bobPriv, alicePubExpected))
    }

    @Test
    fun noiseCipher_encryptDecryptRoundTrip() {
        val key = ByteArray(32) { (it * 7 + 3).toByte() }
        val enc = NoiseCipher(key)
        val dec = NoiseCipher(key)
        val msg1 = "hello yosei pad".toByteArray()
        val msg2 = ByteArray(4096) { it.toByte() }
        assertArrayEquals(msg1, dec.decrypt(enc.encrypt(msg1)))
        assertArrayEquals(msg2, dec.decrypt(enc.encrypt(msg2)))
    }

    @Test
    fun cpace255_generatesValidNonZeroShare_and_matchesHostKeyExchange() {
        val hash = ByteArray(32) { (it + 1).toByte() }
        val viewer = CPace255Viewer("123456", hash, attempt = 1)
        assertEquals(33, viewer.sid.size)
        assertEquals(1.toByte(), viewer.sid[32])
        assertEquals(32, viewer.viewerShareY.size)
        assertFalse(Curve25519.isAllZero(viewer.viewerShareY))

        // Simulate Yosei Mac host side with same code & attempt=0
        val g = CPace255Viewer.computeGenerator(
            prs = "123456".toByteArray(),
            ci = "MacWorkspace/2".toByteArray(),
            sid = viewer.sid
        )
        val hostPriv = Curve25519.generatePrivateKey()
        val hostY = Curve25519.scalarMult(hostPriv, g)

        val viewerIsk = viewer.finish(hostY)
        val hostK = Curve25519.scalarMult(hostPriv, viewer.viewerShareY)
        val hostTranscript = java.io.ByteArrayOutputStream().apply {
            write(CPace255Viewer.lv("CPace255_ISK".toByteArray()))
            write(CPace255Viewer.lv(viewer.sid))
            write(CPace255Viewer.lv(hostK))
            write(CPace255Viewer.lv(viewer.viewerShareY))
            write(CPace255Viewer.lv("viewer".toByteArray()))
            write(CPace255Viewer.lv(hostY))
            write(CPace255Viewer.lv("host".toByteArray()))
        }.toByteArray()
        val hostIsk = java.security.MessageDigest.getInstance("SHA-512").digest(hostTranscript)

        assertArrayEquals(hostIsk, viewerIsk)
        assertArrayEquals(CPace255Viewer.expectedHostTag(hostIsk), CPace255Viewer.expectedHostTag(viewerIsk))
        assertArrayEquals(CPace255Viewer.viewerTag(hostIsk), CPace255Viewer.viewerTag(viewerIsk))
    }

    @Test
    fun datagramCipher_sealOpen_outOfOrder_and_replayProtection() {
        val secret = ByteArray(32) { (it * 13 + 5).toByte() }
        val salt = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val client = DatagramCipher(secret, salt, isInitiator = true)
        val host = DatagramCipher(secret, salt, isInitiator = false)

        val p0 = client.seal("pkt-0".toByteArray())
        val p1 = client.seal("pkt-1".toByteArray())
        val p2 = client.seal("pkt-2".toByteArray())

        // Out-of-order delivery (p2 before p0/p1) should succeed
        assertArrayEquals("pkt-2".toByteArray(), host.open(p2))
        assertArrayEquals("pkt-0".toByteArray(), host.open(p0))
        assertArrayEquals("pkt-1".toByteArray(), host.open(p1))

        // Replay of p1 must be rejected
        assertNull(host.open(p1))

        // Tampered payload must be rejected
        val p3 = client.seal("pkt-3".toByteArray())
        val tampered = p3.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xff).toByte()
        assertNull(host.open(tampered))
        // Original untampered p3 should still succeed since tampered was rejected
        assertArrayEquals("pkt-3".toByteArray(), host.open(p3))

        // Reverse direction (host -> client)
        val reply = host.seal("video-chunk".toByteArray())
        assertEquals(DatagramCipher.MAGIC_W, reply[0])
        assertArrayEquals("video-chunk".toByteArray(), client.open(reply))
    }

    @Test
    fun wire_hvccToAnnexB_and_videoDecode() {
        val nal1 = byteArrayOf(0x40, 0x01, 0x0c, 0x01)
        val nal2 = byteArrayOf(0x26, 0x01, 0xaf.toByte(), 0x11, 0x22)
        val hvcc = ByteBuffer.allocate(4 + nal1.size + 4 + nal2.size).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(nal1.size); put(nal1)
            putInt(nal2.size); put(nal2)
        }.array()

        val annexB = HevcVideoDecoder.hvccToAnnexB(hvcc)
        val expected = byteArrayOf(0, 0, 0, 1) + nal1 + byteArrayOf(0, 0, 0, 1) + nal2
        assertArrayEquals(expected, annexB)

        val framePayload = ByteBuffer.allocate(18 + hvcc.size).order(ByteOrder.BIG_ENDIAN).apply {
            put(YoseiWire.TAG_VIDEO_FRAME)
            put(0x01) // keyframe
            putLong(12345678L)
            putLong(87654321L)
            put(hvcc)
        }.array()
        val decoded = YoseiWire.decodeVideoFrame(framePayload)!!
        assertTrue(decoded.keyframe)
        assertFalse(decoded.still)
        assertEquals(12345678L, decoded.ptsMicros)
        assertArrayEquals(hvcc, decoded.hvccData)
    }

    @Test
    fun wire_micPacket_and_clipboardImage_roundTrip() {
        val opus = byteArrayOf(0x78, 0x01, 0x02, 0x03)
        val mic = YoseiWire.encodeMicPacket(40_000L, opus)
        assertEquals(YoseiWire.TAG_MIC_PACKET, mic[0])
        assertEquals(40_000L, ByteBuffer.wrap(mic, 1, 8).order(ByteOrder.BIG_ENDIAN).long)
        assertArrayEquals(opus, mic.copyOfRange(9, mic.size))

        val encodedText = YoseiWire.encodeClipboardText("你好 Yosei")
        assertEquals(YoseiWire.TAG_CLIPBOARD_ITEM, encodedText[0])
        assertEquals(0x01.toByte(), encodedText[1]) // Mac Yosei v0.9.29 ClipboardType.text == 1
        val decodedText = YoseiWire.decodeClipboardItem(encodedText)!!
        assertEquals(YoseiWire.CLIPBOARD_TEXT, decodedText.type)
        assertEquals("你好 Yosei", String(decodedText.data, Charsets.UTF_8))

        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val encodedImg = YoseiWire.encodeClipboardImage(png, "shot.png")
        assertEquals(0x02.toByte(), encodedImg[1]) // Mac Yosei v0.9.29 ClipboardType.image == 2
        val decodedImg = YoseiWire.decodeClipboardItem(encodedImg)!!
        assertEquals(YoseiWire.CLIPBOARD_IMAGE, decodedImg.type)
        assertEquals("shot.png", decodedImg.name)
        assertArrayEquals(png, decodedImg.data)
    }

    @Test
    fun appShortcuts_contextMatching() {
        val (codeGroup, codeKeys) = AppShortcuts.forBundle("com.microsoft.VSCode")
        assertEquals("Code", codeGroup)
        assertTrue(codeKeys.isNotEmpty())

        val (browserGroup, _) = AppShortcuts.forBundle("com.apple.Safari")
        assertEquals("Browser", browserGroup)

        val (finderGroup, _) = AppShortcuts.forBundle("com.apple.finder")
        assertEquals("Finder", finderGroup)
    }

    @Test
    fun wire_controlCommands_matchMacYoseiProtocol() {
        val hello = YoseiWire.buildHelloControl(
            widthPoints = 1280,
            heightPoints = 800,
            scale = 2.0,
            hz = 60,
            deviceName = "Android Pad",
            modelName = "Pixel Tablet",
            beside = true,
            audioEnabled = true,
            udpEnabled = true,
            qualityMode = app.yosei.pad.protocol.QualityMode.AUTOMATIC,
            sessionMode = app.yosei.pad.protocol.SessionMode.DESKTOP
        )
        assertEquals("hello", hello.getString("t"))
        assertEquals(YoseiWire.WIRE_VERSION.toInt(), hello.getInt("v"))
        assertEquals(1, hello.getInt("udp"))
        assertTrue(hello.getString("knows").contains("audioOutput/1"))
        assertTrue(hello.getString("knows").contains("inputDatagrams/1"))

        val canvas = YoseiWire.buildCanvasControl(800, 1280, 2.0, 60)
        assertEquals("canvas", canvas.getString("t"))
        assertEquals(800, canvas.getInt("w"))
        assertEquals(1280, canvas.getInt("h"))

        val audioOut = YoseiWire.buildAudioDestinationControl(app.yosei.pad.protocol.AudioDestination.BOTH)
        assertEquals("audioOutput", audioOut.getString("t"))
        assertEquals("both", audioOut.getString("kind"))

        val bring = YoseiWire.buildBringWindowControl(42)
        assertEquals("windows", bring.getString("t"))
        assertEquals("bring", bring.getString("kind"))
        assertEquals(42, bring.getInt("code"))

        // Low Data Mode uses t="data", kind="low"|"automatic" (Mac Yosei 0x10027cf1c)
        val lowData = YoseiWire.buildVideoQualityControl(app.yosei.pad.protocol.QualityMode.LOW_DATA)
        assertEquals("data", lowData.getString("t"))
        assertEquals("low", lowData.getString("kind"))

        val autoData = YoseiWire.buildVideoQualityControl(app.yosei.pad.protocol.QualityMode.AUTOMATIC)
        assertEquals("data", autoData.getString("t"))
        assertEquals("automatic", autoData.getString("kind"))

        // Volume setVolume uses Double x in 0.0..1.0 (Mac Yosei 0x10027e590)
        val setVol = YoseiWire.buildSetVolumeControl(0.65)
        assertEquals("media", setVol.getString("t"))
        assertEquals("setVolume", setVol.getString("kind"))
        assertEquals(0.65, setVol.getDouble("x"), 1e-6)

        // Gamepad model enum is case-sensitive "xbox" | "dualSense" (Mac Yosei 0x100639418)
        val padOn = YoseiWire.buildPadEnableControl(true, "dualsense")
        assertEquals("pad", padOn.getString("t"))
        assertEquals("on", padOn.getString("kind"))
        assertEquals("dualSense", padOn.getString("model"))
        assertEquals("xbox", YoseiWire.buildPadEnableControl(true, "XBOX").getString("model"))

        // Window auto-fill uses t="follow" with "fill" token (Mac Yosei 0x100278400 / 0x10062b7d8)
        val fillOn = YoseiWire.buildFillWindowsControl(true)
        assertEquals("follow", fillOn.getString("t"))
        assertTrue(fillOn.getString("kind").split(",").contains("fill"))
        val fillOff = YoseiWire.buildFillWindowsControl(false)
        assertEquals("follow", fillOff.getString("t"))
        assertFalse(fillOff.getString("kind").split(",").contains("fill"))

        // Raising an app window uses kind="raise" + code + optional bundleId in msg (Mac Yosei 0x10027ee84)
        val raiseWin = YoseiWire.buildActivateWindowControl(77, "com.apple.Safari")
        assertEquals("appWindows", raiseWin.getString("t"))
        assertEquals("raise", raiseWin.getString("kind"))
        assertEquals(77, raiseWin.getInt("code"))
        assertEquals("com.apple.Safari", raiseWin.getString("msg"))

        // Spaces switch sequence uses begin -> change(dx) -> end(dx, vx) (Mac Yosei 0x1004a1c14)
        val spacesSeq = YoseiWire.buildSpacesSwitchSequence("left")
        assertEquals(3, spacesSeq.size)
        assertEquals("begin", spacesSeq[0].getString("kind"))
        assertEquals("change", spacesSeq[1].getString("kind"))
        assertEquals(0.65, spacesSeq[1].getDouble("dx"), 1e-6)
        assertEquals("end", spacesSeq[2].getString("kind"))
        assertEquals(0.65, spacesSeq[2].getDouble("dx"), 1e-6)
        assertEquals(1.5, spacesSeq[2].getDouble("vx"), 1e-6)

        // Expose carries bundleId in msg (Mac Yosei 0x10027f900)
        val expose = YoseiWire.buildExposeControl("com.apple.finder")
        assertEquals("expose", expose.getString("t"))
        assertEquals("com.apple.finder", expose.getString("msg"))

        // Agent stop carries target id in msg (Mac Yosei 0x10027ce40)
        val stopAgent = YoseiWire.buildAgentControl("stop", "claude-1")
        assertEquals("agent", stopAgent.getString("t"))
        assertEquals("stop", stopAgent.getString("kind"))
        assertEquals("claude-1", stopAgent.getString("msg"))

        val smartMag = YoseiWire.buildSmartZoomControl(0.4, 0.6)
        assertEquals("smartMagnify", smartMag.getString("t"))

        // Verify DatagramCipher host (isInitiator=false) uses k0 for sendKey (matching Mac Yosei w3=0)
        val secret = ByteArray(32) { (it + 9).toByte() }
        val salt = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val okm = DatagramCipher.hkdfSha256(secret, salt, "MacWorkspace/2 datagram keys".toByteArray(), 64)
        val k0 = okm.copyOfRange(0, 32)
        val host = DatagramCipher(secret, salt, isInitiator = false)
        val sealedByHost = host.seal("mac-frame".toByteArray())
        // Decrypt directly with k0 to prove Mac host sendKey == k0 and viewer receiveKey == k0
        val header = sealedByHost.copyOfRange(0, 9)
        val nonce = ByteArray(12).also { System.arraycopy(header, 1, it, 4, 8) }
        val aes = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(
            javax.crypto.Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(k0, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, nonce)
        )
        aes.updateAAD(header)
        val pt = aes.doFinal(sealedByHost, 9, sealedByHost.size - 9)
        assertArrayEquals("mac-frame".toByteArray(), pt)

        // Verify Mac Yosei v0.9.29 clipboard chunk DATA (0x08 0x00) and ACK (0x08 0x01) framing
        val dataChunk = YoseiWire.encodeClipboardChunkData(
            transferId = 77L,
            offset = 0,
            total = 50_000,
            source = "hello".toByteArray()
        )
        val decodedData = YoseiWire.decodeClipboardChunk(dataChunk) as YoseiWire.DecodedClipboardChunkPacket.Data
        assertEquals(77L, decodedData.transferId)
        assertEquals(0, decodedData.offset)
        assertEquals(50_000, decodedData.total)
        assertEquals("hello", String(decodedData.data))

        val ackFrame = YoseiWire.encodeClipboardChunkAck(transferId = 77L, ackedOffset = 16_384)
        assertEquals(14, ackFrame.size)
        val decodedAck = YoseiWire.decodeClipboardChunk(ackFrame) as YoseiWire.DecodedClipboardChunkPacket.Ack
        assertEquals(77L, decodedAck.transferId)
        assertEquals(16_384, decodedAck.ackedOffset)
    }

    @Test
    fun clipboardTransferEngine_bidirectionalChunkedImageAndOrderedCompletion() {
        val aToB = ArrayList<ByteArray>()
        val bToA = ArrayList<ByteArray>()
        val receivedByB = ArrayList<YoseiWire.DecodedClipboardItem>()
        val receivedByA = ArrayList<YoseiWire.DecodedClipboardItem>()

        lateinit var engineA: app.yosei.pad.protocol.ClipboardTransferEngine
        lateinit var engineB: app.yosei.pad.protocol.ClipboardTransferEngine
        engineA = app.yosei.pad.protocol.ClipboardTransferEngine(
            sendFrame = { aToB.add(it) },
            onItemReceived = { receivedByA.add(it) }
        )
        engineB = app.yosei.pad.protocol.ClipboardTransferEngine(
            sendFrame = { bToA.add(it) },
            onItemReceived = { receivedByB.add(it) }
        )

        // 40 KiB PNG image requires 3 stop-and-wait 16 KiB chunks (0x08 0x00) + ACKs (0x08 0x01)
        val bigPng = ByteArray(40 * 1024) { ((it * 31 + 7) and 0xff).toByte() }
        var pasteReady = false
        engineA.enqueueOutgoing(
            encodedItem = YoseiWire.encodeClipboardImage(bigPng, "photo.png"),
            peerSupportsChunks = true,
            onComplete = { pasteReady = true }
        )

        // Pump frames between A and B until idle
        var chunksSent = 0
        var acksSent = 0
        while (aToB.isNotEmpty() || bToA.isNotEmpty()) {
            while (aToB.isNotEmpty()) {
                val f = aToB.removeAt(0)
                assertEquals(YoseiWire.TAG_CLIPBOARD_CHUNK, f[0])
                assertEquals(YoseiWire.CLIPBOARD_CHUNK_DATA, f[1])
                chunksSent++
                engineB.onChunkPacket(f)
            }
            while (bToA.isNotEmpty()) {
                val f = bToA.removeAt(0)
                assertEquals(YoseiWire.TAG_CLIPBOARD_CHUNK, f[0])
                assertEquals(YoseiWire.CLIPBOARD_CHUNK_ACK, f[1])
                acksSent++
                engineA.onChunkPacket(f)
            }
        }

        assertEquals(3, chunksSent)
        assertEquals(3, acksSent)
        assertTrue("onComplete must fire strictly after final peer ACK", pasteReady)
        assertEquals(1, receivedByB.size)
        assertEquals(YoseiWire.CLIPBOARD_IMAGE, receivedByB[0].type)
        assertEquals("photo.png", receivedByB[0].name)
        assertArrayEquals(bigPng, receivedByB[0].data)
        assertTrue(receivedByA.isEmpty())
    }

    @Test
    fun builtInTailnet_addressDetection_and_statusParsing() {
        assertTrue(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("100.64.0.1"))
        assertTrue(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("100.127.255.254"))
        assertTrue(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("studio-mac-mini.tail1234.ts.net"))
        assertFalse(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("192.0.2.10"))
        assertFalse(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("100.63.1.1"))
        assertFalse(app.yosei.pad.tailnet.BuiltInTailnetManager.isTailscaleAddress("100.128.1.1"))

        val sampleJson = """
            {
              "state": "running",
              "authURL": "",
              "selfIP": "100.64.0.30",
              "selfDNS": "yosei-pad.tail9999.ts.net",
              "tailnetName": "user@example.com",
              "error": "",
              "lastBridgeError": "dial tcp 100.64.0.10:7700 failed (18ms): connect: connection refused",
              "peers": [
                {
                  "id": "p1",
                  "hostName": "studio-mac-mini",
                  "dnsName": "studio-mac-mini.tail9999.ts.net",
                  "tailscaleIPs": ["100.64.0.10"],
                  "os": "macOS",
                  "online": true,
                  "active": true,
                  "relay": "hkg",
                  "curAddr": "192.0.2.10:41641"
                }
              ]
            }
        """.trimIndent()
        val st = app.yosei.pad.tailnet.BuiltInTailnetManager.parseStatusJson(sampleJson)
        assertEquals(app.yosei.pad.tailnet.BuiltInTailnetState.RUNNING, st.state)
        assertEquals("100.64.0.30", st.selfIp)
        assertEquals(1, st.peers.size)
        assertTrue(st.peers[0].isMac)
        assertEquals("100.64.0.10", st.peers[0].primaryIp)
        assertEquals(
            "dial tcp 100.64.0.10:7700 failed (18ms): connect: connection refused",
            st.lastBridgeError
        )

        val refusedMsg = app.yosei.pad.tailnet.BuiltInTailnetManager.formatBridgeFailureMessage(
            "100.64.0.10",
            7700,
            "dial tcp 100.64.0.10:7700 failed (72ms): connect: connection refused"
        )
        assertTrue(refusedMsg.contains("100.64.0.10"))
        assertTrue(refusedMsg.contains("7700"))
        assertTrue(refusedMsg.contains("拒绝"))

        val timeoutMsg = app.yosei.pad.tailnet.BuiltInTailnetManager.formatBridgeFailureMessage(
            "100.64.0.28",
            7700,
            "dial tcp 100.64.0.28:7700 failed (10002ms): context deadline exceeded"
        )
        assertTrue(timeoutMsg.contains("超时"))

        val hsPrivate = org.json.JSONObject(String(YoseiWire.buildHandshakePayload("Pad", true, privateVPN = true)))
        assertTrue(hsPrivate.getBoolean("privateVPN"))
        assertEquals("builtInSignIn", YoseiWire.buildBuiltInSignInControl().getString("t"))
    }

    @Test
    fun macDiscovery_tailnetFilter_onlyIncludesOnlineYoseiVerifiedMacs() {
        val peers = listOf(
            app.yosei.pad.tailnet.TailnetPeer(
                id = "p-ready",
                hostName = "studio-macmini",
                dnsName = "studio-macmini.tail.ts.net",
                tailscaleIps = listOf("100.64.0.10"),
                os = "macOS",
                online = true,
                active = true,
                relay = "hkg",
                curAddr = "192.0.2.10:41641"
            ),
            app.yosei.pad.tailnet.TailnetPeer(
                id = "p-noyosei",
                hostName = "home-gateway-mac",
                dnsName = "home-gateway-mac.tail.ts.net",
                tailscaleIps = listOf("100.64.0.12"),
                os = "macOS",
                online = true,
                active = false,
                relay = "hkg",
                curAddr = ""
            ),
            app.yosei.pad.tailnet.TailnetPeer(
                id = "p-offline",
                hostName = "Office Mac Pro",
                dnsName = "macpro.tail.ts.net",
                tailscaleIps = listOf("100.64.0.18"),
                os = "macOS",
                online = false,
                active = false,
                relay = "",
                curAddr = ""
            ),
            app.yosei.pad.tailnet.TailnetPeer(
                id = "p-probing",
                hostName = "macbook-air",
                dnsName = "mba.tail.ts.net",
                tailscaleIps = listOf("100.64.0.22"),
                os = "macOS",
                online = true,
                active = false,
                relay = "sin",
                curAddr = ""
            )
        )
        val probes = mapOf(
            "100.64.0.10" to app.yosei.pad.tailnet.TailnetPeerProbe(
                ip = "100.64.0.10",
                state = app.yosei.pad.tailnet.TailnetYoseiProbeState.AVAILABLE,
                hostKeyBase64 = "abc123key==",
                hostName = "Studio Mac mini",
                checkedAtMs = 1000L
            ),
            "100.64.0.12" to app.yosei.pad.tailnet.TailnetPeerProbe(
                ip = "100.64.0.12",
                state = app.yosei.pad.tailnet.TailnetYoseiProbeState.UNAVAILABLE,
                checkedAtMs = 1000L
            ),
            "100.64.0.22" to app.yosei.pad.tailnet.TailnetPeerProbe(
                ip = "100.64.0.22",
                state = app.yosei.pad.tailnet.TailnetYoseiProbeState.PROBING,
                checkedAtMs = 1000L
            )
        )

        val discovered = app.yosei.pad.protocol.MacDiscovery.filterVerifiedTailnetPeers(peers, probes)
        assertEquals(1, discovered.size)
        assertEquals("100.64.0.10", discovered[0].host)
        assertEquals("Studio Mac mini", discovered[0].name)
        assertEquals("abc123key==", discovered[0].hostKeyBase64)
        assertEquals("Tailscale", discovered[0].source)
    }

    @Test
    fun macUnlockCrypto_transcript_x963_and_ecdsa_match_macYosei_v0929() {
        val macKey = ByteArray(32) { (0x10 + it).toByte() }
        val viewerKey = ByteArray(32) { (0x40 + it).toByte() }
        val handshakeHash = ByteArray(32) { (0x70 + it).toByte() }
        val nonce = ByteArray(32) { (0xA0 + it).toByte() }
        val version = 7

        val transcript = MacUnlockCrypto.buildUnlockTranscript(
            macKey = macKey,
            viewerKey = viewerKey,
            handshakeHash = handshakeHash,
            nonce = nonce,
            version = version
        )
        // Exact layout:
        // "yosei.unlock.v1"(15) + [4+6]("unlock") + 4*[4+32] + [4](version BE) = 15 + 10 + 144 + 4 = 173 bytes
        assertEquals(173, transcript.size)
        assertEquals("yosei.unlock.v1", String(transcript.copyOfRange(0, 15), Charsets.US_ASCII))
        assertEquals(6, ByteBuffer.wrap(transcript, 15, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertEquals("unlock", String(transcript.copyOfRange(19, 25), Charsets.US_ASCII))
        assertEquals(32, ByteBuffer.wrap(transcript, 25, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(macKey, transcript.copyOfRange(29, 61))
        assertEquals(32, ByteBuffer.wrap(transcript, 61, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(viewerKey, transcript.copyOfRange(65, 97))
        assertEquals(32, ByteBuffer.wrap(transcript, 97, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(handshakeHash, transcript.copyOfRange(101, 133))
        assertEquals(32, ByteBuffer.wrap(transcript, 133, 4).order(ByteOrder.BIG_ENDIAN).int)
        assertArrayEquals(nonce, transcript.copyOfRange(137, 169))
        assertEquals(7, ByteBuffer.wrap(transcript, 169, 4).order(ByteOrder.BIG_ENDIAN).int)

        // Generate real NIST P-256 keypair, export 65B X9.63 public key, sign DER, verify with JCA
        val kpg = java.security.KeyPairGenerator.getInstance("EC")
        kpg.initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
        val kp = kpg.generateKeyPair()
        val x963 = MacUnlockCrypto.encodeP256PublicKeyX963(kp.public as java.security.interfaces.ECPublicKey)
        assertEquals(65, x963.size)
        assertEquals(0x04.toByte(), x963[0])

        val sigDer = MacUnlockCrypto.signTranscriptDer(kp.private, transcript)
        assertEquals(0x30.toByte(), sigDer[0]) // ASN.1 SEQUENCE tag for DER ECDSA signature
        val verifier = java.security.Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(kp.public)
        verifier.update(transcript)
        assertTrue(verifier.verify(sigDer))
    }

    @Test
    fun wire_unlockProtocol_messages_and_capability_roundTrip() {
        assertTrue(YoseiWire.FULL_CAPABILITIES.split(",").contains("unlock/1"))

        val hello = YoseiWire.buildUnlockHelloControl()
        assertEquals("unlock", hello.getString("t"))
        assertEquals("hello", hello.getString("kind"))

        val setup = YoseiWire.buildUnlockSetUpControl("s3cret!", "BAAAA==", "faceID")
        assertEquals("unlock", setup.getString("t"))
        assertEquals("setUp", setup.getString("kind"))
        val setupInner = org.json.JSONObject(setup.getString("msg"))
        val expectedPwdB64 = java.util.Base64.getEncoder().encodeToString("s3cret!".toByteArray(Charsets.UTF_8))
        assertEquals(expectedPwdB64, setupInner.getString("password"))
        assertEquals("BAAAA==", setupInner.getString("signingKey"))
        assertEquals("faceID", setupInner.getString("biometry"))

        val approve = YoseiWire.buildUnlockApproveControl("nonce==", "sig==", "key==", 3)
        assertEquals("approve", approve.getString("kind"))
        val approveInner = org.json.JSONObject(approve.getString("msg"))
        assertEquals("nonce==", approveInner.getString("nonce"))
        assertEquals("sig==", approveInner.getString("signature"))
        assertEquals("key==", approveInner.getString("key"))
        assertEquals(3, approveInner.getInt("version"))

        val awayOn = YoseiWire.buildUnlockAwayControl(true)
        assertEquals("away", awayOn.getString("kind"))
        assertEquals(1, awayOn.getInt("code"))

        val state = YoseiWire.parseUnlockState("""{"locked":true,"setUp":true,"account":"demo","away":true}""")!!
        assertTrue(state.locked)
        assertTrue(state.setUp)
        assertEquals("demo", state.account)
        assertTrue(state.away)

        assertEquals("abc123==", YoseiWire.parseUnlockChallengeNonce("""{"nonce":"abc123=="}"""))
        val res = YoseiWire.parseUnlockResult("""{"ok":true,"key":"newKey==","version":4}""")!!
        assertTrue(res.ok)
        assertEquals("newKey==", res.keyBase64)
        assertEquals(4, res.version)
    }
}
