// Edited with Claude.

package com.swent.polyloop.utils

import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.functions
import com.google.firebase.storage.storage
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail

/**
 * Points Firebase Auth, Firestore, Storage and Functions at the local Firebase emulators (ports in
 * firebase.json), so tests never touch the real project. Call [connect] first thing in a test's
 * setup.
 */
object FirebaseEmulator {
  // From inside the Android emulator, 10.0.2.2 is the computer running it.
  private const val HOST = "10.0.2.2"
  internal const val AUTH_PORT = 9099
  internal const val FIRESTORE_PORT = 8080
  internal const val STORAGE_PORT = 9199
  internal const val FUNCTIONS_PORT = 5001

  /**
   * The emulators every emulator test needs. The Functions emulator is left out: only the tests
   * that call Cloud Functions or wait for a trigger need it, and they pass `withFunctions = true`
   * to [connect].
   */
  internal val PORTS = listOf(AUTH_PORT, FIRESTORE_PORT, STORAGE_PORT)
  private const val TIMEOUT_MS = 2000
  private const val REQUEST_TIMEOUT_MS = 10_000
  internal const val TRIES = 5
  internal const val PAUSE_MS = 1000L
  /** The most bytes a test downloads from the Storage emulator, more than any test file holds. */
  internal const val MAX_BYTES = 1024L
  internal const val NOT_RUNNING =
      "The Firebase emulators are not running. Start them with: firebase emulators:start"

  /**
   * True once a check found the emulators down, until one finds them up again: later checks try
   * only once, so a run without the emulators fails each test at once instead of after [TRIES].
   */
  private var foundDown = false

  /** True once Firebase points at the emulators, for the rest of the app process. */
  var connected = false
    private set

  /**
   * Fails the test with a clear message if the emulators of [PORTS] are not running, and the
   * Functions emulator too if [withFunctions], for the tests that call Cloud Functions.
   */
  fun connect(withFunctions: Boolean = false) {
    try {
      requireRunning(
          ports = if (withFunctions) PORTS + FUNCTIONS_PORT else PORTS,
          tries = if (foundDown) 1 else TRIES,
      )
      foundDown = false
    } catch (e: AssertionError) {
      foundDown = true
      throw e
    }
    // useEmulator may only be called once per app process, before Firebase is used.
    if (connected) return
    Firebase.auth.useEmulator(HOST, AUTH_PORT)
    Firebase.firestore.useEmulator(HOST, FIRESTORE_PORT)
    Firebase.storage.useEmulator(HOST, STORAGE_PORT)
    // The Functions run in FUNCTIONS_REGION, as deployed.
    Firebase.functions(FUNCTIONS_REGION).useEmulator(HOST, FUNCTIONS_PORT)
    connected = true
  }

  /**
   * Marks [email] as verified, like clicking the link in the verification email. The Auth emulator
   * sends no real emails; it lists the codes of the links it would have sent.
   */
  suspend fun verifyEmail(email: String) {
    val projectId = FirebaseApp.getInstance().options.projectId
    val json = request("GET", "http://$HOST:$AUTH_PORT/emulator/v1/projects/$projectId/oobCodes")
    val codes = JSONObject(json).getJSONArray("oobCodes")
    val code =
        (0 until codes.length())
            .map { codes.getJSONObject(it) }
            .last {
              it.getString("email") == email && it.getString("requestType") == "VERIFY_EMAIL"
            }
            .getString("oobCode")
    Firebase.auth.applyActionCode(code).await()
  }

  /**
   * Creates an account for [email], verifies its email and leaves it signed in, with an ID token
   * that already says the email is verified, as the Security Rules require. Returns its uid.
   */
  suspend fun signUpVerified(
      email: String = "test-${UUID.randomUUID()}@epfl.ch",
      password: String = "password123",
  ): String {
    val user = Firebase.auth.createUserWithEmailAndPassword(email, password).await().user!!
    user.sendEmailVerification().await()
    verifyEmail(email)
    // Refresh the ID token so the Security Rules see email_verified = true.
    user.reload().await()
    user.getIdToken(true).await()
    return user.uid
  }

  /**
   * Creates the document at [path] (e.g. "users/abc") with [fields], skipping the Security Rules as
   * an admin would. For test data that belongs to another user, which the app may not write.
   */
  fun createDocumentAsAdmin(path: String, fields: Map<String, Any?>) {
    val collection = path.substringBeforeLast('/')
    val id = path.substringAfterLast('/')
    val body = JSONObject().put("fields", toFields(fields))
    request("POST", "${documentsUrl()}/$collection?documentId=$id", body.toString(), asAdmin = true)
  }

  /**
   * Replaces [fields] in the existing document at [path], keeping its other fields, skipping the
   * Security Rules. For a change another user or a Cloud Function makes while the app is open.
   */
  fun updateDocumentAsAdmin(path: String, fields: Map<String, Any?>) {
    commitAsAdmin(
        documentWrite(path, fields)
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray(fields.keys.toList())))
            .put("currentDocument", JSONObject().put("exists", true))
    )
  }

  /**
   * Writes the document at [path] with only [fields], whether it exists or not, skipping the
   * Security Rules. For a document a Cloud Function may have created already.
   */
  fun setDocumentAsAdmin(path: String, fields: Map<String, Any?>) {
    commitAsAdmin(documentWrite(path, fields))
  }

  private fun documentWrite(path: String, fields: Map<String, Any?>): JSONObject {
    val name = documentsUrl().substringAfter("/v1/") + "/$path"
    return JSONObject()
        .put("update", JSONObject().put("name", name).put("fields", toFields(fields)))
  }

  // Sent as a commit, because HttpURLConnection cannot send PATCH.
  private fun commitAsAdmin(write: JSONObject) {
    val body = JSONObject().put("writes", JSONArray().put(write))
    request("POST", "${documentsUrl()}:commit", body.toString(), asAdmin = true)
  }

  /**
   * Deletes the document at [path], skipping the Security Rules. A missing document is no error.
   */
  fun deleteDocumentAsAdmin(path: String) {
    request("DELETE", "${documentsUrl()}/$path", asAdmin = true)
  }

  /**
   * Deletes every document of the collection at [path] (at most one page of 300), skipping the
   * Security Rules. For documents the app wrote with ids the test does not know, e.g. messages.
   */
  fun deleteCollectionAsAdmin(path: String) {
    val json = request("GET", "${documentsUrl()}/$path?pageSize=300", asAdmin = true)
    val documents = JSONObject(json).optJSONArray("documents") ?: return
    (0 until documents.length()).forEach { i ->
      val name = documents.getJSONObject(i).getString("name")
      deleteDocumentAsAdmin(name.substringAfter("/documents/"))
    }
  }

  private fun documentsUrl(): String {
    val projectId = FirebaseApp.getInstance().options.projectId
    return "http://$HOST:$FIRESTORE_PORT/v1/projects/$projectId/databases/(default)/documents"
  }

  /** Sends a bounded HTTP request to an emulator and returns the response body. */
  private fun request(
      method: String,
      url: String,
      body: String? = null,
      asAdmin: Boolean = false,
  ): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = REQUEST_TIMEOUT_MS
    connection.readTimeout = REQUEST_TIMEOUT_MS
    // The Firestore emulator lets this token skip the Security Rules.
    if (asAdmin) connection.setRequestProperty("Authorization", "Bearer owner")
    return try {
      if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.outputStream.use { it.write(body.toByteArray()) }
      }
      val code = connection.responseCode
      check(code in 200..299) {
        "$method $url failed ($code): ${connection.errorStream?.bufferedReader()?.readText()}"
      }
      connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
      connection.disconnect()
    }
  }

  /** The fields of a Firestore REST document. Covers the types the tests write. */
  private fun toFields(fields: Map<String, Any?>): JSONObject =
      JSONObject().apply { fields.forEach { (name, value) -> put(name, toValue(value)) } }

  private fun toValue(value: Any?): JSONObject =
      when (value) {
        null -> JSONObject().put("nullValue", JSONObject.NULL)
        is String -> JSONObject().put("stringValue", value)
        is Boolean -> JSONObject().put("booleanValue", value)
        is Int,
        is Long -> JSONObject().put("integerValue", value.toString())
        is Double -> JSONObject().put("doubleValue", value)
        is Timestamp ->
            JSONObject()
                .put(
                    "timestampValue",
                    Instant.ofEpochSecond(value.seconds, value.nanoseconds.toLong()).toString(),
                )
        is GeoPoint ->
            JSONObject()
                .put(
                    "geoPointValue",
                    JSONObject().put("latitude", value.latitude).put("longitude", value.longitude),
                )
        is List<*> ->
            JSONObject()
                .put("arrayValue", JSONObject().put("values", JSONArray(value.map(::toValue))))
        is Map<*, *> ->
            JSONObject()
                .put(
                    "mapValue",
                    JSONObject().put("fields", toFields(value.mapKeys { it.key.toString() })),
                )
        else -> throw IllegalArgumentException("Unsupported field value: $value")
      }

  /**
   * Fails the test unless the emulator on each of [ports] answers [isUp] within [tries] tries,
   * [pause]d [PAUSE_MS] apart: on a busy CI runner, a running emulator can be too slow to answer
   * once.
   */
  internal fun requireRunning(
      ports: List<Int> = PORTS,
      isUp: (Int) -> Boolean = ::isRunning,
      pause: (Long) -> Unit = Thread::sleep,
      tries: Int = TRIES,
  ) {
    if (!ports.all { port -> answers(port, isUp, pause, tries) }) fail(NOT_RUNNING)
  }

  private fun answers(
      port: Int,
      isUp: (Int) -> Boolean,
      pause: (Long) -> Unit,
      tries: Int,
  ): Boolean {
    repeat(tries - 1) {
      if (isUp(port)) return true
      pause(PAUSE_MS)
    }
    return isUp(port)
  }

  /** True if an emulator answers on [port]. Any status code counts: only the answer matters. */
  private fun isRunning(port: Int): Boolean {
    val connection = URL("http://$HOST:$port").openConnection() as HttpURLConnection
    // Both timeouts, so a port that accepts the connection but never answers fails fast.
    connection.connectTimeout = TIMEOUT_MS
    connection.readTimeout = TIMEOUT_MS
    return try {
      connection.responseCode > 0
    } catch (e: IOException) {
      false
    } finally {
      connection.disconnect()
    }
  }
}
