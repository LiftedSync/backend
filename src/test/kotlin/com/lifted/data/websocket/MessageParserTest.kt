package com.lifted.data.websocket

import com.lifted.data.model.Platform
import com.lifted.data.model.VideoState
import kotlin.test.*

class MessageParserTest {

    @Test
    fun `parse CreateRoomMessage`() {
        val json = """{"type":"create_room","userName":"Alice","platform":"youtube"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<CreateRoomMessage>(result)
        assertEquals("Alice", result.userName)
        assertEquals(Platform.YOUTUBE, result.platform)
    }

    @Test
    fun `parse JoinRoomMessage`() {
        val json = """{"type":"join_room","roomId":"ABCD","userName":"Bob"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<JoinRoomMessage>(result)
        assertEquals("ABCD", result.roomId)
        assertEquals("Bob", result.userName)
    }

    @Test
    fun `parse VideoUpdateMessage`() {
        val json = """{"type":"video_update","state":"playing","currentTime":123.45}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<VideoUpdateMessage>(result)
        assertEquals(VideoState.PLAYING, result.state)
        assertEquals(123.45, result.currentTime)
    }

    @Test
    fun `parse NavigateMessage`() {
        val json = """{"type":"navigate","url":"https://youtube.com/watch?v=abc123"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<NavigateMessage>(result)
        assertEquals("https://youtube.com/watch?v=abc123", result.url)
        assertEquals(0.0, result.currentTime)
        assertFalse(result.excludeSelf)
    }

    @Test
    fun `parse NavigateMessage with currentTime and excludeSelf`() {
        val json = """{"type":"navigate","url":"https://youtube.com/watch?v=abc123","currentTime":48.5,"excludeSelf":true}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<NavigateMessage>(result)
        assertEquals("https://youtube.com/watch?v=abc123", result.url)
        assertEquals(48.5, result.currentTime)
        assertTrue(result.excludeSelf)
    }

    @Test
    fun `parse ChangePlatformMessage with currentTime`() {
        val json = """{"type":"change_platform","platform":"netflix","url":"https://www.netflix.com/watch/123","currentTime":64.5}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<ChangePlatformMessage>(result)
        assertEquals(Platform.NETFLIX, result.platform)
        assertEquals("https://www.netflix.com/watch/123", result.url)
        assertEquals(64.5, result.currentTime)
    }

    @Test
    fun `parse ChangePlatformMessage without currentTime defaults to zero`() {
        val json = """{"type":"change_platform","platform":"primevideo","url":"https://www.primevideo.com/detail/1"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<ChangePlatformMessage>(result)
        assertEquals(Platform.PRIMEVIDEO, result.platform)
        assertEquals("https://www.primevideo.com/detail/1", result.url)
        assertEquals(0.0, result.currentTime)
    }

    @Test
    fun `parse HeartbeatMessage`() {
        val json = """{"type":"heartbeat"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<HeartbeatMessage>(result)
    }

    @Test
    fun `parse LeaveRoomMessage`() {
        val json = """{"type":"leave_room"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<LeaveRoomMessage>(result)
    }

    @Test
    fun `parse CreateRoomMessage with currentTime`() {
        val json = """{"type":"create_room","userName":"Alice","platform":"youtube","currentTime":42.5}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<CreateRoomMessage>(result)
        assertEquals("Alice", result.userName)
        assertEquals(Platform.YOUTUBE, result.platform)
        assertEquals(42.5, result.currentTime)
    }

    @Test
    fun `parse CreateRoomMessage without currentTime defaults to zero`() {
        val json = """{"type":"create_room","userName":"Alice","platform":"youtube"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<CreateRoomMessage>(result)
        assertEquals(0.0, result.currentTime)
    }

    @Test
    fun `parse invalid JSON returns null`() {
        val invalidJson = """not valid json at all"""

        val result = MessageParser.parseClientMessage(invalidJson)

        assertNull(result)
    }

    @Test
    fun `parse unknown type returns null`() {
        val json = """{"type":"unknown_type","data":"test"}"""

        val result = MessageParser.parseClientMessage(json)

        assertNull(result)
    }

    @Test
    fun `parse missing type returns null`() {
        val json = """{"userName":"Alice","platform":"youtube"}"""

        val result = MessageParser.parseClientMessage(json)

        assertNull(result)
    }

    @Test
    fun `parse ignores unknown fields`() {
        val json = """{"type":"join_room","roomId":"ABCD","userName":"Bob","clientVersion":"2.0"}"""

        val result = MessageParser.parseClientMessage(json)

        assertIs<JoinRoomMessage>(result)
        assertEquals("ABCD", result.roomId)
    }
}
