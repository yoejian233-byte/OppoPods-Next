package moe.chenxy.oppopods.pods

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 第一梯队 OPPO SPP 扩展协议纯 JVM 单元测试。
 */
class Tier1ProtocolTest {

    @Test
    fun keyFunctionsBuildAndParseResponseAndNotify() {
        val entries = listOf(
            KeyFunctionEntry(deviceType = 1, deviceButton = 1, buttonAction = 2, function = GestureFunctionCodec.WIRE_PLAY_PAUSE),
            KeyFunctionEntry(deviceType = 2, deviceButton = 1, buttonAction = 11, function = GestureFunctionCodec.WIRE_NOISE_CONTROL),
        )
        val query = Tier1Protocol.buildQueryKeyFunctions()
        assertEquals(Tier1Cmd.KEY_FUNCTION_QUERY, CalibrationProtocol.commandOf(query))

        val setPacket = Tier1Protocol.buildSetKeyFunctions(entries)
        assertEquals(Tier1Cmd.KEY_FUNCTION_SET, CalibrationProtocol.commandOf(setPacket))
        assertArrayEquals(
            byteArrayOf(
                2,
                1, 1, 2, GestureFunctionCodec.WIRE_PLAY_PAUSE.toByte(),
                2, 1, 11, GestureFunctionCodec.WIRE_NOISE_CONTROL.toByte(),
            ),
            CalibrationProtocol.payloadOf(setPacket),
        )

        val response = OppoPackets.buildPacket(
            Tier1Cmd.KEY_FUNCTION_RESPONSE,
            payload = byteArrayOf(0x00, 0x02, 1, 1, 2, 1, 2, 1, 11, 8),
        )
        assertEquals(entries, Tier1Protocol.parseKeyFunctions(response))

        val errResponse = OppoPackets.buildPacket(
            Tier1Cmd.KEY_FUNCTION_RESPONSE,
            payload = byteArrayOf(0x01, 0x01, 1, 1, 2, 1),
        )
        assertNull(Tier1Protocol.parseKeyFunctions(errResponse))

        val notifyDirect = OppoPackets.buildPacket(
            Tier1Cmd.KEY_FUNCTION_NOTIFY,
            payload = byteArrayOf(0x01, 1, 1, 3, 6),
        )
        assertEquals(
            listOf(KeyFunctionEntry(1, 1, 3, GestureFunctionCodec.WIRE_NEXT_TRACK)),
            Tier1Protocol.parseKeyFunctions(notifyDirect),
        )

        val notifyWithStatus = OppoPackets.buildPacket(
            Tier1Cmd.KEY_FUNCTION_NOTIFY,
            payload = byteArrayOf(0x00, 0x01, 2, 1, 2, 5),
        )
        assertEquals(
            listOf(KeyFunctionEntry(2, 1, 2, GestureFunctionCodec.WIRE_PREV_TRACK)),
            Tier1Protocol.parseKeyFunctions(notifyWithStatus),
        )
    }

    @Test
    fun gestureFunctionCodecRoundTripsStandardAndLegacyBits() {
        val bits = GestureFunctionCodec.extractSupportedBits(
            GestureFunctionCodec.BIT_NEXT_TRACK or
                GestureFunctionCodec.BIT_PLAY_PAUSE or
                GestureFunctionCodec.BIT_NONE or
                GestureFunctionCodec.BIT_CAMERA_ASSIST,
        )
        assertEquals(
            listOf(
                GestureFunctionCodec.BIT_PLAY_PAUSE,
                GestureFunctionCodec.BIT_NEXT_TRACK,
                GestureFunctionCodec.BIT_CAMERA_ASSIST,
                GestureFunctionCodec.BIT_NONE,
            ),
            bits,
        )

        for (bit in listOf(
            GestureFunctionCodec.BIT_VOICE_ASSISTANT,
            GestureFunctionCodec.BIT_PLAY_PAUSE,
            GestureFunctionCodec.BIT_PREV_TRACK,
            GestureFunctionCodec.BIT_NEXT_TRACK,
            GestureFunctionCodec.BIT_NOISE_CONTROL,
            GestureFunctionCodec.BIT_GAME_MODE,
            GestureFunctionCodec.BIT_CALL_ANSWER_HANGUP,
            GestureFunctionCodec.BIT_CALL_REJECT,
            GestureFunctionCodec.BIT_NONE,
        )) {
            val wire = GestureFunctionCodec.bitmaskToWire(bit)
            assertEquals(bit, GestureFunctionCodec.wireToBitmask(wire))
        }

        assertEquals(4, GestureFunctionCodec.bitmaskToWire(GestureFunctionCodec.BIT_PREV_TRACK, legacyOnePlusBuds = true))
        assertEquals(5, GestureFunctionCodec.bitmaskToWire(GestureFunctionCodec.BIT_NEXT_TRACK, legacyOnePlusBuds = true))
        assertEquals(GestureFunctionCodec.BIT_NEXT_TRACK, GestureFunctionCodec.wireToBitmask(5, legacyOnePlusBuds = true))
    }

    @Test
    fun ancCycleBuildAndParseUnifiedAndPerEar() {
        val queryLeft = Tier1Protocol.buildQueryAncCycle(3)
        assertEquals(Tier1Cmd.NOISE_CYCLE_QUERY, CalibrationProtocol.commandOf(queryLeft))
        assertArrayEquals(byteArrayOf(0x02, 0x03), CalibrationProtocol.payloadOf(queryLeft))

        val setUnified = Tier1Protocol.buildSetAncCycle(type = 1, mask = 0x07)
        assertEquals(Tier1Cmd.NOISE_CYCLE_SET, CalibrationProtocol.commandOf(setUnified))
        assertArrayEquals(byteArrayOf(0x02, 0x01, 0x07), CalibrationProtocol.payloadOf(setUnified))

        val setWide = Tier1Protocol.buildSetAncCycle(type = 4, mask = 0x0305)
        assertArrayEquals(byteArrayOf(0x02, 0x04, 0x05, 0x03), CalibrationProtocol.payloadOf(setWide))

        val respAction2 = OppoPackets.buildPacket(
            Tier1Cmd.NOISE_CYCLE_RESPONSE,
            payload = byteArrayOf(0x00, 0x02, 0x03, 0x05),
        )
        assertEquals(AncCycleConfig(type = 3, mask = 0x05), Tier1Protocol.parseAncCycle(respAction2))

        val respAction3 = OppoPackets.buildPacket(
            Tier1Cmd.NOISE_CYCLE_RESPONSE,
            payload = byteArrayOf(0x00, 0x03, 0x04, 0x05, 0x03),
        )
        assertEquals(AncCycleConfig(type = 4, mask = 0x0305), Tier1Protocol.parseAncCycle(respAction3))

        val wrongStatus = OppoPackets.buildPacket(
            Tier1Cmd.NOISE_CYCLE_RESPONSE,
            payload = byteArrayOf(0x01, 0x02, 0x01, 0x07),
        )
        assertNull(Tier1Protocol.parseAncCycle(wrongStatus))
    }

    @Test
    fun findDeviceAndPersonalNoiseAndResultEvents() {
        val ringOn = Tier1Protocol.buildFindDevice(true)
        assertEquals(Tier1Cmd.FIND_DEVICE_SET, CalibrationProtocol.commandOf(ringOn))
        assertArrayEquals(byteArrayOf(0x01), CalibrationProtocol.payloadOf(ringOn))
        assertArrayEquals(byteArrayOf(0x00), CalibrationProtocol.payloadOf(Tier1Protocol.buildFindDevice(false)))
        assertEquals(0, Tier1Protocol.parseFindDeviceAck(OppoPackets.buildPacket(Tier1Cmd.FIND_DEVICE_RESPONSE, payload = byteArrayOf(0x00))))

        assertEquals(Tier1Cmd.PERSONAL_NOISE_EXIST_QUERY, CalibrationProtocol.commandOf(Tier1Protocol.buildPersonalNoiseExistQuery()))
        assertEquals(true, Tier1Protocol.parsePersonalNoiseExist(OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_EXIST_RESPONSE, payload = byteArrayOf(0x00, 0x01))))
        assertEquals(false, Tier1Protocol.parsePersonalNoiseExist(OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_EXIST_RESPONSE, payload = byteArrayOf(0x00, 0x00))))

        assertArrayEquals(byteArrayOf(PersonalNoiseConst.ACTION_START.toByte()), CalibrationProtocol.payloadOf(Tier1Protocol.buildPersonalNoiseAction(PersonalNoiseConst.ACTION_START)))
        assertEquals(PersonalNoiseConst.RESULT_CALL_OR_MEDIA, Tier1Protocol.parsePersonalNoiseActionAck(OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_ACTION_RESPONSE, payload = byteArrayOf(0x08))))
        assertEquals(PersonalNoiseConst.RESULT_CALL_OR_MEDIA, Tier1Protocol.parsePersonalNoiseActionAck(OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_ACTION_RESPONSE, payload = byteArrayOf(0x09))))
        assertEquals(PersonalNoiseConst.ERROR_LOW_BATTERY, Tier1Protocol.parsePersonalNoiseActionAck(OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_ACTION_RESPONSE, payload = byteArrayOf(16))))

        assertEquals(
            PersonalNoiseConst.RESULT_WINDY,
            Tier1Protocol.parsePersonalNoiseResultEvent(OppoPackets.buildPacket(Tier1Cmd.EVENT_NOTIFY, payload = byteArrayOf(Tier1Cmd.EVENT_PERSONAL_NOISE.toByte(), 3))),
        )
    }

    @Test
    fun bassEnginePromptVolumeTapLevelAndSmartCall() {
        val setBass = Tier1Protocol.buildBassEngineSet(minValue = -6, maxValue = 6, currentValue = -4)
        assertEquals(Tier1Cmd.BASS_ENGINE_SET, CalibrationProtocol.commandOf(setBass))
        assertArrayEquals(byteArrayOf((-6).toByte(), 6, (-4).toByte()), CalibrationProtocol.payloadOf(setBass))

        val bassResp = OppoPackets.buildPacket(Tier1Cmd.BASS_ENGINE_RESPONSE, payload = byteArrayOf(0x00, (-6).toByte(), 6, (-4).toByte()))
        assertEquals(BassEngineState(minValue = -6, maxValue = 6, currentValue = -4, known = true), Tier1Protocol.parseBassEngine(bassResp))

        val bassNotify3 = OppoPackets.buildPacket(Tier1Cmd.BASS_ENGINE_NOTIFY, payload = byteArrayOf((-5).toByte(), 5, 2))
        assertEquals(BassEngineState(minValue = -5, maxValue = 5, currentValue = 2, known = true), Tier1Protocol.parseBassEngine(bassNotify3))

        val bassNotify4 = OppoPackets.buildPacket(Tier1Cmd.BASS_ENGINE_NOTIFY, payload = byteArrayOf(0x00, (-6).toByte(), 6, 3))
        assertEquals(BassEngineState(minValue = -6, maxValue = 6, currentValue = 3, known = true), Tier1Protocol.parseBassEngine(bassNotify4))
        assertEquals(0, Tier1Protocol.parseBassEngineAck(OppoPackets.buildPacket(Tier1Cmd.BASS_ENGINE_SET_RESPONSE, payload = byteArrayOf(0x00))))

        assertArrayEquals(byteArrayOf(0x08), CalibrationProtocol.payloadOf(Tier1Protocol.buildPromptVolumeSet(8)))
        assertEquals(8, Tier1Protocol.parsePromptVolume(OppoPackets.buildPacket(Tier1Cmd.PROMPT_VOLUME_RESPONSE, payload = byteArrayOf(0x00, 0x08))))
        assertEquals(7, Tier1Protocol.parsePromptVolume(OppoPackets.buildPacket(Tier1Cmd.PROMPT_VOLUME_SET_RESPONSE, payload = byteArrayOf(0x00, 0x07))))
        assertEquals(4, Tier1Protocol.parsePromptVolume(OppoPackets.buildPacket(Tier1Cmd.EVENT_NOTIFY, payload = byteArrayOf(Tier1Cmd.EVENT_PROMPT_VOLUME.toByte(), 0x04))))

        assertArrayEquals(byteArrayOf(0x05), CalibrationProtocol.payloadOf(Tier1Protocol.buildTapLevelSet(9)))
        assertEquals(TapLevelState(value = 3, defaultValue = 2, known = true), Tier1Protocol.parseTapLevel(OppoPackets.buildPacket(Tier1Cmd.TAP_LEVEL_RESPONSE, payload = byteArrayOf(0x00, 0x03, 0x02))))

        assertArrayEquals(byteArrayOf(0x01), CalibrationProtocol.payloadOf(Tier1Protocol.buildSmartCallSet(true)))
        assertEquals(false, Tier1Protocol.parseSmartCall(OppoPackets.buildPacket(Tier1Cmd.SMART_CALL_RESPONSE, payload = byteArrayOf(0x00, 0x00))))
    }

    @Test
    fun featureSwitchesCorrelateSeqAndParseAllKnownFeatureIds() {
        val featureIds = listOf(
            Tier1FeatureId.WEAR_DETECTION,
            Tier1FeatureId.VOCAL_ENHANCE,
            Tier1FeatureId.PERSONAL_NOISE,
            Tier1FeatureId.SMART_CALL,
            Tier1FeatureId.CONTROL_AUTO_VOLUME,
            Tier1FeatureId.ADAPTIVE_VOLUME,
            Tier1FeatureId.LONG_PRESS_VOLUME,
        )
        val query = Tier1Protocol.buildFeatureQuery(featureIds + Tier1FeatureId.WEAR_DETECTION)
        assertEquals(Cmd.QUERY_STATUS, CalibrationProtocol.commandOf(query))
        val queryPayload = CalibrationProtocol.payloadOf(query)!!
        assertEquals(featureIds.size, queryPayload[0].toInt() and 0xFF)

        featureIds.forEach { fid ->
            val packet = Tier1Protocol.buildFeatureSet(fid, enabled = true)
            assertEquals(Cmd.SET_GAME_MODE, CalibrationProtocol.commandOf(packet))
            assertEquals(fid, Tier1Protocol.featureIdFromSetSeq(packet))
            assertArrayEquals(byteArrayOf(fid.toByte(), 0x01), CalibrationProtocol.payloadOf(packet))
        }

        val queryResp = OppoPackets.buildPacket(
            Cmd.QUERY_STATUS_RESPONSE,
            payload = byteArrayOf(
                0x00, 0x05,
                Tier1FeatureId.WEAR_DETECTION.toByte(), 0x01,
                Tier1FeatureId.VOCAL_ENHANCE.toByte(), 0x00,
                Tier1FeatureId.PERSONAL_NOISE.toByte(), 0x01,
                Tier1FeatureId.CONTROL_AUTO_VOLUME.toByte(), 0x01,
                Tier1FeatureId.ADAPTIVE_VOLUME.toByte(), 0x00,
            ),
        )
        val map = Tier1Protocol.parseFeatureStatusMap(queryResp)
        assertNotNull(map)
        assertEquals(true, map!![Tier1FeatureId.WEAR_DETECTION])
        assertEquals(false, map[Tier1FeatureId.VOCAL_ENHANCE])
        assertEquals(true, map[Tier1FeatureId.PERSONAL_NOISE])
        assertEquals(true, map[Tier1FeatureId.CONTROL_AUTO_VOLUME])
        assertEquals(false, map[Tier1FeatureId.ADAPTIVE_VOLUME])

        val notify = OppoPackets.buildPacket(
            Cmd.FEATURE_SWITCH_NOTIFY,
            payload = byteArrayOf(Tier1FeatureId.LONG_PRESS_VOLUME.toByte(), 0x01),
        )
        assertEquals(mapOf(Tier1FeatureId.LONG_PRESS_VOLUME to true), Tier1Protocol.parseFeatureStatusMap(notify))
        assertEquals(mapOf(Tier1FeatureId.LONG_PRESS_VOLUME to true), SwitchFeatureNotifyParser.parse(notify))

        val setResp = OppoPackets.buildPacket(
            Cmd.SET_GAME_MODE_RESPONSE,
            payload = byteArrayOf(0x00, Tier1FeatureId.LONG_PRESS_VOLUME.toByte(), 0x01),
        )
        val parsedSet = SwitchFeatureSetParser.parse(setResp)
        assertNotNull(parsedSet)
        assertEquals(Tier1FeatureId.LONG_PRESS_VOLUME, parsedSet!!.featureId)
        assertEquals(1, parsedSet.value)
        assertEquals(mapOf(Tier1FeatureId.LONG_PRESS_VOLUME to true), Tier1Protocol.parseFeatureStatusMap(setResp))
        assertFalse(parsedSet.featureId == Tier1FeatureId.WEAR_DETECTION)
    }

    @Test
    fun gestureWireMapperMatchesHeyMelodyProtocolForEncoX3Controls() {
        // Enco X3 媒体手势：单按(16)、双按(17)、三按(18)、滑动(5)、长按(20) -> button=1, action=1,2,3,5,4
        val mediaCases = listOf(
            16 to 1,
            17 to 2,
            18 to 3,
            5 to 5,
            20 to 4,
        )
        mediaCases.forEach { (modelAction, expectedWireAction) ->
            assertEquals(1, Tier1GestureWireMapper.toProtocolDeviceButton(modelAction))
            assertEquals(expectedWireAction, Tier1GestureWireMapper.toProtocolButtonAction(modelAction))
            assertEquals(
                listOf(1),
                Tier1GestureWireMapper.toProtocolDeviceTypesForSend(
                    uiDeviceType = 1,
                    action = modelAction,
                    showEar = 0,
                    hasPerEar = true,
                ),
            )
            val perEarEntry = KeyFunctionEntry(
                deviceType = 2,
                deviceButton = 1,
                buttonAction = expectedWireAction,
                function = GestureFunctionCodec.WIRE_NEXT_TRACK,
            )
            assertTrue(Tier1GestureWireMapper.matchesKeyFunctionEntry(perEarEntry, uiDeviceType = 2, action = modelAction))
            assertFalse(Tier1GestureWireMapper.matchesKeyFunctionEntry(perEarEntry, uiDeviceType = 1, action = modelAction))

            val unifiedEntry = perEarEntry.copy(deviceType = 4)
            assertTrue(Tier1GestureWireMapper.matchesKeyFunctionEntry(unifiedEntry, uiDeviceType = 1, action = modelAction))
            assertTrue(Tier1GestureWireMapper.matchesKeyFunctionEntry(unifiedEntry, uiDeviceType = 2, action = modelAction))
        }

        // Enco X3 通话手势：32/33/34 -> deviceType=4, deviceButton=6, buttonAction=1/2/3
        val callCases = listOf(
            32 to 1,
            33 to 2,
            34 to 3,
        )
        callCases.forEach { (modelAction, expectedWireAction) ->
            assertEquals(6, Tier1GestureWireMapper.toProtocolDeviceButton(modelAction))
            assertEquals(expectedWireAction, Tier1GestureWireMapper.toProtocolButtonAction(modelAction))
            assertEquals(
                listOf(4),
                Tier1GestureWireMapper.toProtocolDeviceTypesForSend(
                    uiDeviceType = 1,
                    action = modelAction,
                    showEar = 0,
                    hasPerEar = true,
                ),
            )
            val callEntry = KeyFunctionEntry(
                deviceType = 4,
                deviceButton = 6,
                buttonAction = expectedWireAction,
                function = GestureFunctionCodec.WIRE_CALL_ANSWER_HANGUP,
            )
            assertTrue(Tier1GestureWireMapper.matchesKeyFunctionEntry(callEntry, uiDeviceType = 1, action = modelAction))
            assertTrue(Tier1GestureWireMapper.matchesKeyFunctionEntry(callEntry, uiDeviceType = 2, action = modelAction))
        }

        // 其余按键形态：21/24 -> button=0；22 -> action=6；28..37 -> button=6
        assertEquals(0, Tier1GestureWireMapper.toProtocolDeviceButton(21))
        assertEquals(0, Tier1GestureWireMapper.toProtocolDeviceButton(24))
        assertEquals(6, Tier1GestureWireMapper.toProtocolButtonAction(22))
        assertEquals(6, Tier1GestureWireMapper.toProtocolButtonAction(31))
        assertEquals(2, Tier1GestureWireMapper.toProtocolButtonAction(36))
        assertEquals(37, Tier1GestureWireMapper.toProtocolButtonAction(37))
    }

    @Test
    fun advancedManagementBuildersAndParsers() {
        // Firmware: 0x8105 [status][count] "1,2,116,2,2,116,3,2,100".
        val firmwareText = "1,2,116,2,2,116,3,2,100".toByteArray()
        val firmware = Tier1Protocol.parseFirmware(
            OppoPackets.buildPacket(
                Tier1Cmd.FIRMWARE_RESPONSE,
                payload = byteArrayOf(0x00, 0x03) + firmwareText,
            ),
        )
        assertEquals(
            listOf(
                FirmwareVersionEntry(1, 2, "116"),
                FirmwareVersionEntry(2, 2, "116"),
                FirmwareVersionEntry(3, 2, "100"),
            ),
            firmware,
        )
        val firmwareState = Tier1FeatureState(firmwareEntries = firmware.orEmpty())
        assertEquals("116", firmwareState.firmwareVersion(1))
        assertEquals("100", firmwareState.firmwareVersion(3))
        assertNull(firmwareState.firmwareVersion(4))

        // Game sound: 0x812B [00][selected][count][types].
        assertEquals(
            GameSoundState(selectedType = 3, types = listOf(3, 0), known = true),
            Tier1Protocol.parseGameSound(
                OppoPackets.buildPacket(Tier1Cmd.GAME_SOUND_RESPONSE, payload = byteArrayOf(0x00, 0x03, 0x02, 0x03, 0x00)),
            ),
        )
        assertArrayEquals(
            byteArrayOf(0x03, 0x01),
            CalibrationProtocol.payloadOf(Tier1Protocol.buildSetGameSound(3)),
        )

        // Device list: two entries, MACs are reversed on the wire.
        val entry1Name = "My Phone".toByteArray()
        val entry1 = byteArrayOf(6, 5, 4, 3, 2, 1) + byteArrayOf(
            (3 + entry1Name.size).toByte(), 0x02, 0x03, entry1Name.size.toByte(),
        ) + entry1Name
        val entry2Name = "Watch".toByteArray()
        val entry2 = byteArrayOf(0x66, 0x55, 0x44, 0x33, 0x22, 0x11) + byteArrayOf(
            (3 + entry2Name.size).toByte(), 0x00, 0x00, entry2Name.size.toByte(),
        ) + entry2Name
        val devices = Tier1Protocol.parseSourceDevices(
            OppoPackets.buildPacket(
                Tier1Cmd.SOURCE_DEVICES_RESPONSE,
                payload = byteArrayOf(0x00, 0x02) + entry1 + entry2,
            ),
        )
        assertEquals(2, devices?.size)
        assertEquals("01:02:03:04:05:06", devices!![0].address)
        assertEquals("My Phone", devices[0].name)
        assertTrue(devices[0].connected)
        assertTrue(devices[0].currentHost)
        assertTrue(devices[0].mainAudio)
        assertEquals("11:22:33:44:55:66", devices[1].address)
        assertEquals("Watch", devices[1].name)
        assertFalse(devices[1].connected)

        // Push form: 0x0204 [06][count] ...
        val pushed = Tier1Protocol.parseSourceDevices(
            OppoPackets.buildPacket(
                Tier1Cmd.EVENT_NOTIFY,
                payload = byteArrayOf(0x06, 0x01) + entry1,
            ),
        )
        assertEquals(1, pushed?.size)
        assertEquals("My Phone", pushed!![0].name)

        // Preferred device: automatic and pinned (wire order reversed).
        assertEquals(
            PreferredDeviceState(address = null, known = true),
            Tier1Protocol.parsePreferredDevice(
                OppoPackets.buildPacket(Tier1Cmd.PREFERRED_DEVICE_RESPONSE, payload = byteArrayOf(0x00, 0x02, 0x00)),
            ),
        )
        assertEquals(
            PreferredDeviceState(address = "01:02:03:04:05:06", known = true),
            Tier1Protocol.parsePreferredDevice(
                OppoPackets.buildPacket(
                    Tier1Cmd.PREFERRED_DEVICE_RESPONSE,
                    payload = byteArrayOf(0x00, 0x02, 0x01, 6, 5, 4, 3, 2, 1),
                ),
            ),
        )
        assertArrayEquals(
            byteArrayOf(0x04, 0x00),
            CalibrationProtocol.payloadOf(Tier1Protocol.buildSetPreferredDevice(null)!!),
        )
        assertArrayEquals(
            byteArrayOf(0x04, 0x01, 1, 2, 3, 4, 5, 6),
            CalibrationProtocol.payloadOf(Tier1Protocol.buildSetPreferredDevice("01:02:03:04:05:06")!!),
        )

        // Multi-connect operation: [op][MAC display order].
        assertArrayEquals(
            byteArrayOf(0x02, 1, 2, 3, 4, 5, 6),
            CalibrationProtocol.payloadOf(
                Tier1Protocol.buildMultiConnect(Tier1Cmd.MULTI_CONNECT_OP_DISCONNECT, "01:02:03:04:05:06")!!,
            ),
        )
        assertEquals(0, Tier1Protocol.parseMultiConnectAck(OppoPackets.buildPacket(Tier1Cmd.MULTI_CONNECT_RESPONSE, payload = byteArrayOf(0x00))))
        assertEquals(15, Tier1Protocol.parseMultiConnectAck(OppoPackets.buildPacket(Tier1Cmd.MULTI_CONNECT_RESPONSE, payload = byteArrayOf(0x0F))))

        // Head motion and host auto-switch state.
        assertEquals(1, Tier1Protocol.parseHeadMotionType(OppoPackets.buildPacket(Tier1Cmd.HEAD_MOTION_RESPONSE, payload = byteArrayOf(0x00, 0x01))))
        assertArrayEquals(byteArrayOf(0x01), CalibrationProtocol.payloadOf(Tier1Protocol.buildSetHeadMotionType(1)))
        assertArrayEquals(
            byteArrayOf(0x08, 0x00, 0x01),
            CalibrationProtocol.payloadOf(Tier1Protocol.buildHostAutoSwitch(true)),
        )
        assertArrayEquals(
            byteArrayOf(0x08, 0x00, 0x00),
            CalibrationProtocol.payloadOf(Tier1Protocol.buildHostAutoSwitch(false)),
        )

        // Device-originated requests.
        assertTrue(Tier1Protocol.parseCameraShutterRequest(OppoPackets.buildPacket(Tier1Cmd.CAMERA_SHUTTER_REQUEST)))
        val timeReply = Tier1Protocol.buildReplyTime(0x42, 1_700_000_000L)
        assertEquals(0x8500, CalibrationProtocol.commandOf(timeReply))
        assertEquals(0x42, Tier1Protocol.seqOf(timeReply))
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0xF1.toByte(), 0x53, 0x65),
            CalibrationProtocol.payloadOf(timeReply),
        )
    }

    @Test
    fun advancedStateSurvivesJsonRoundTrip() {
        val state = Tier1FeatureState(
            firmwareEntries = listOf(
                FirmwareVersionEntry(1, 2, "116"),
                FirmwareVersionEntry(2, 2, "116"),
                FirmwareVersionEntry(3, 2, "100"),
            ),
            gameSound = GameSoundState(selectedType = 3, types = listOf(3, 0), known = true),
            cameraShutterEnabled = true,
            cameraShutterArmed = true,
            deviceLostRemindEnabled = false,
            longPowerEnabled = true,
            sleepDetectionEnabled = false,
            headMotionEnabled = true,
            headMotionType = 1,
            sourceDevices = listOf(
                SourceDevice(
                    address = "01:02:03:04:05:06",
                    name = "My Phone",
                    connected = true,
                    currentHost = true,
                    mainAudio = true,
                    playing = false,
                    deviceType = 1,
                    rawState = 2,
                ),
            ),
            sourceDevicesKnown = true,
            preferredDevice = PreferredDeviceState("01:02:03:04:05:06", known = true),
            autoSwitchLinkEnabled = true,
            multiDeviceControlSupported = true,
            multiDeviceLastError = null,
        )
        val encoded = Json.encodeToString(Tier1FeatureState.serializer(), state)
        assertEquals(state, Json.decodeFromString(Tier1FeatureState.serializer(), encoded))
    }
}
