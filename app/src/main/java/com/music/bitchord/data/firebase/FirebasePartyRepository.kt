package com.music.bitchord.data.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class FirebasePartyRepository(
    private val database: FirebaseDatabase = FirebaseDatabase.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
) {
    suspend fun ensureAnonymousSignIn(): String? = runCatching {
        val current = auth.currentUser
        if (current != null) return@runCatching current.uid
        auth.signInAnonymously().await().user?.uid
    }.getOrNull()

    fun currentUserId(): String? = auth.currentUser?.uid

    fun observeMembers(roomCode: String): Flow<List<PartyMemberState>> =
        observeList(room("members", roomCode)) { snap -> snap.toMemberState() }

    suspend fun joinRoom(roomCode: String, name: String, avatarUrl: String): Boolean {
        val uid = ensureAnonymousSignIn() ?: return false
        val ref = room("members", roomCode).child(uid)
        val payload = mapOf(
            "id" to uid,
            "name" to name,
            "avatarUrl" to avatarUrl,
            "joinedAtMs" to ServerValue.TIMESTAMP,
            "online" to true,
        )
        return runCatching {
            ref.onDisconnect().removeValue().await()
            ref.setValue(payload).await()
            true
        }.getOrDefault(false)
    }

    suspend fun leaveRoom(roomCode: String): Boolean {
        val uid = currentUserId() ?: ensureAnonymousSignIn() ?: return false
        return runCatching {
            room("members", roomCode).child(uid).removeValue().await()
            true
        }.getOrDefault(false)
    }

    fun observePlayback(roomCode: String): Flow<PartyPlaybackState?> =
        observeValue(room("playback", roomCode)) { it.toPlaybackState() }

    suspend fun publishPlayback(roomCode: String, state: PartyPlaybackState): Boolean {
        val uid = ensureAnonymousSignIn() ?: return false
        val payload = mapOf(
            "videoId" to state.videoId,
            "title" to state.title,
            "artist" to state.artist,
            "thumbnailUrl" to state.thumbnailUrl,
            "positionMs" to state.positionMs,
            "isPlaying" to state.isPlaying,
            "updatedAtMs" to ServerValue.TIMESTAMP,
            "updatedBy" to uid,
        )
        return runCatching {
            room("playback", roomCode).setValue(payload).await()
            true
        }.getOrDefault(false)
    }

    fun observeChat(roomCode: String): Flow<List<PartyChatMessage>> =
        observeList(room("chat", roomCode)) { snap -> snap.toChatMessage() }

    suspend fun sendChat(roomCode: String, text: String, senderName: String): Boolean {
        val uid = ensureAnonymousSignIn() ?: return false
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val ref = room("chat", roomCode).push()
        val payload = mapOf(
            "id" to (ref.key ?: UUID.randomUUID().toString()),
            "senderId" to uid,
            "senderName" to senderName,
            "text" to trimmed,
            "sentAtMs" to ServerValue.TIMESTAMP,
        )
        return runCatching {
            ref.setValue(payload).await()
            true
        }.getOrDefault(false)
    }

    fun observeSongRequests(roomCode: String): Flow<List<PartySongRequest>> =
        observeList(room("requests", roomCode)) { snap -> snap.toSongRequest() }

    suspend fun requestSong(
        roomCode: String,
        videoId: String,
        title: String,
        artist: String,
        thumbnailUrl: String,
        requestedByName: String,
    ): Boolean {
        val uid = ensureAnonymousSignIn() ?: return false
        val ref = room("requests", roomCode).push()
        val payload = mapOf(
            "id" to (ref.key ?: UUID.randomUUID().toString()),
            "videoId" to videoId,
            "title" to title,
            "artist" to artist,
            "thumbnailUrl" to thumbnailUrl,
            "requestedBy" to uid,
            "requestedByName" to requestedByName,
            "requestedAtMs" to ServerValue.TIMESTAMP,
            "votes" to 0,
        )
        return runCatching {
            ref.setValue(payload).await()
            true
        }.getOrDefault(false)
    }

    suspend fun voteSongRequest(roomCode: String, requestId: String, delta: Int): Boolean {
        ensureAnonymousSignIn() ?: return false
        val ref = room("requests", roomCode).child(requestId).child("votes")
        return runCatching {
            val current = ref.get().await().getValue(Int::class.java) ?: 0
            ref.setValue(current + delta).await()
            true
        }.getOrDefault(false)
    }

    fun observeBlindTest(roomCode: String): Flow<PartyBlindTestState?> =
        observeValue(room("blindTest", roomCode)) { it.toBlindTestState() }

    suspend fun publishBlindTest(roomCode: String, state: PartyBlindTestState): Boolean {
        val uid = ensureAnonymousSignIn() ?: return false
        val payload = mapOf(
            "active" to state.active,
            "videoId" to state.videoId,
            "title" to state.title,
            "artist" to state.artist,
            "options" to state.options,
            "answer" to state.answer,
            "endsAtMs" to state.endsAtMs,
            "updatedBy" to uid,
            "updatedAtMs" to ServerValue.TIMESTAMP,
        )
        return runCatching {
            room("blindTest", roomCode).setValue(payload).await()
            true
        }.getOrDefault(false)
    }

    private fun room(kind: String, roomCode: String) =
        database.getReference("party_rooms").child(safeRoomCode(roomCode)).child(kind)

    private fun safeRoomCode(roomCode: String): String =
        roomCode.trim().uppercase().replace(Regex("[^A-Z0-9_-]"), "_").ifBlank { "ROOM" }

    private fun <T> observeValue(
        ref: com.google.firebase.database.DatabaseReference,
        map: (DataSnapshot) -> T?,
    ): Flow<T?> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                trySend(map(snapshot))
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    private fun <T> observeList(
        ref: com.google.firebase.database.DatabaseReference,
        map: (DataSnapshot) -> T?,
    ): Flow<List<T>> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull(map)
                trySend(items)
            }

            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    private fun DataSnapshot.toMemberState(): PartyMemberState? {
        val id = string("id") ?: key ?: return null
        return PartyMemberState(
            id = id,
            name = string("name").orEmpty(),
            avatarUrl = string("avatarUrl").orEmpty(),
            joinedAtMs = long("joinedAtMs"),
            online = bool("online"),
        )
    }

    private fun DataSnapshot.toPlaybackState(): PartyPlaybackState? {
        if (!exists()) return null
        return PartyPlaybackState(
            videoId = string("videoId").orEmpty(),
            title = string("title").orEmpty(),
            artist = string("artist").orEmpty(),
            thumbnailUrl = string("thumbnailUrl").orEmpty(),
            positionMs = long("positionMs"),
            isPlaying = bool("isPlaying"),
            updatedAtMs = long("updatedAtMs"),
            updatedBy = string("updatedBy").orEmpty(),
        )
    }

    private fun DataSnapshot.toChatMessage(): PartyChatMessage? {
        val id = string("id") ?: key ?: return null
        val text = string("text").orEmpty()
        if (text.isBlank()) return null
        return PartyChatMessage(
            id = id,
            senderId = string("senderId").orEmpty(),
            senderName = string("senderName").orEmpty(),
            text = text,
            sentAtMs = long("sentAtMs"),
        )
    }

    private fun DataSnapshot.toSongRequest(): PartySongRequest? {
        val id = string("id") ?: key ?: return null
        val videoId = string("videoId").orEmpty()
        val title = string("title").orEmpty()
        if (videoId.isBlank() && title.isBlank()) return null
        return PartySongRequest(
            id = id,
            videoId = videoId,
            title = title,
            artist = string("artist").orEmpty(),
            thumbnailUrl = string("thumbnailUrl").orEmpty(),
            requestedBy = string("requestedBy").orEmpty(),
            requestedByName = string("requestedByName").orEmpty(),
            requestedAtMs = long("requestedAtMs"),
            votes = int("votes"),
        )
    }

    private fun DataSnapshot.toBlindTestState(): PartyBlindTestState? {
        if (!exists()) return null
        val options = child("options").children.mapNotNull { it.getValue(String::class.java) }
        return PartyBlindTestState(
            active = bool("active"),
            videoId = string("videoId").orEmpty(),
            title = string("title").orEmpty(),
            artist = string("artist").orEmpty(),
            options = options,
            answer = string("answer").orEmpty(),
            endsAtMs = long("endsAtMs"),
            updatedBy = string("updatedBy").orEmpty(),
        )
    }

    private fun DataSnapshot.string(key: String): String? = child(key).getValue(String::class.java)

    private fun DataSnapshot.long(key: String): Long {
        val value = child(key).value
        return when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull() ?: 0L
            else -> 0L
        }
    }

    private fun DataSnapshot.int(key: String): Int {
        val value = child(key).value
        return when (value) {
            is Number -> value.toInt()
            is String -> value.toIntOrNull() ?: 0
            else -> 0
        }
    }

    private fun DataSnapshot.bool(key: String): Boolean {
        val value = child(key).value
        return when (value) {
            is Boolean -> value
            is String -> value.equals("true", ignoreCase = true)
            is Number -> value.toInt() != 0
            else -> false
        }
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
