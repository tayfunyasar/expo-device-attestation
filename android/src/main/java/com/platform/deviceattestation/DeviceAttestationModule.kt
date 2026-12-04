package com.platform.deviceattestation

import android.content.Context
import android.os.Build
import android.util.Base64
import com.google.android.gms.tasks.Task
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityException
import com.google.android.play.core.integrity.StandardIntegrityManager
import com.google.android.play.core.integrity.model.IntegrityDialogResponseCode
import com.google.android.play.core.integrity.model.IntegrityDialogTypeCode
import com.google.android.play.core.integrity.model.StandardIntegrityErrorCode
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import io.sentry.Sentry
import io.sentry.SentryLevel
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

private fun captureUnknownPlayIntegrityFailure(stage: String, code: String, error: Exception): String? {
  if (error is StandardIntegrityException) return null
  return try {
    captureWithSentry(stage, code, error)
  } catch (absent: NoClassDefFoundError) {
    null
  }
}

private fun captureWithSentry(stage: String, code: String, error: Exception): String? {
  if (!Sentry.isEnabled()) return null
  val safe = Exception("Play Integrity $stage failed (exceptionClass=${error.javaClass.name})")
  safe.stackTrace = error.stackTrace
  return Sentry.captureException(safe) { scope ->
    scope.setTag("device_attestation_stage", stage)
    scope.setTag("device_attestation_native_code", code)
    scope.setTag("device_attestation_exception_class", error.javaClass.name)
    scope.setLevel(SentryLevel.ERROR)
  }.toString()
}

private fun rejectPlayIntegrity(promise: Promise, stage: String, stageCode: String, error: Exception) {
  val errorCode = (error as? StandardIntegrityException)?.errorCode
  val code = when (errorCode) {
    StandardIntegrityErrorCode.NETWORK_ERROR -> "ERR_PLAY_INTEGRITY_NETWORK_ERROR"
    StandardIntegrityErrorCode.GOOGLE_SERVER_UNAVAILABLE -> "ERR_PLAY_INTEGRITY_GOOGLE_SERVER_UNAVAILABLE"
    StandardIntegrityErrorCode.CLIENT_TRANSIENT_ERROR -> "ERR_PLAY_INTEGRITY_CLIENT_TRANSIENT_ERROR"
    StandardIntegrityErrorCode.TOO_MANY_REQUESTS -> "ERR_PLAY_INTEGRITY_TOO_MANY_REQUESTS"
    StandardIntegrityErrorCode.INTERNAL_ERROR -> "ERR_PLAY_INTEGRITY_INTERNAL_ERROR"
    StandardIntegrityErrorCode.CANNOT_BIND_TO_SERVICE -> "ERR_PLAY_INTEGRITY_CANNOT_BIND_TO_SERVICE"
    else -> stageCode
  }
  val nativeEventId = captureUnknownPlayIntegrityFailure(stage, code, error)
  val message = buildString {
    append("Play Integrity $stage failed (errorCode=$errorCode, exceptionClass=${error.javaClass.name}")
    if (nativeEventId != null) append(", nativeEventId=$nativeEventId")
    append(")")
  }
  promise.reject(code, message, error)
}

class DeviceAttestationModule : Module() {
  companion object {
    private val providerTasks =
      mutableMapOf<Long, Task<StandardIntegrityManager.StandardIntegrityTokenProvider>>()

    private fun providerFor(
      context: Context,
      projectNumber: Long
    ): Task<StandardIntegrityManager.StandardIntegrityTokenProvider> = synchronized(providerTasks) {
      val existing = providerTasks[projectNumber]
      if (existing != null && (!existing.isComplete || existing.isSuccessful)) {
        return@synchronized existing
      }

      val task = IntegrityManagerFactory.createStandard(context.applicationContext).prepareIntegrityToken(
        StandardIntegrityManager.PrepareIntegrityTokenRequest.builder()
          .setCloudProjectNumber(projectNumber)
          .build()
      )
      providerTasks[projectNumber] = task
      task.addOnCompleteListener {
        if (!it.isSuccessful) {
          synchronized(providerTasks) {
            if (providerTasks[projectNumber] === task) {
              providerTasks.remove(projectNumber)
            }
          }
        }
      }
      task
    }

    private fun invalidateProvider(
      projectNumber: Long,
      task: Task<StandardIntegrityManager.StandardIntegrityTokenProvider>
    ) {
      synchronized(providerTasks) {
        if (providerTasks[projectNumber] === task) {
          providerTasks.remove(projectNumber)
        }
      }
    }
  }

  @Volatile
  private var lastResponse: StandardIntegrityManager.StandardIntegrityToken? = null

  private fun requestToken(
    context: Context,
    projectNumber: Long,
    requestHash: String,
    promise: Promise,
    mayRefreshProvider: Boolean
  ) {
    val task = providerFor(context, projectNumber)
    task.addOnSuccessListener { provider ->
      provider.request(
        StandardIntegrityManager.StandardIntegrityTokenRequest.builder()
          .setRequestHash(requestHash)
          .build()
      ).addOnSuccessListener { response ->
        lastResponse = response
        promise.resolve(mapOf("token" to response.token(), "deviceModel" to Build.MODEL))
      }.addOnFailureListener { error ->
        if ((error as? StandardIntegrityException)?.errorCode == StandardIntegrityErrorCode.INTEGRITY_TOKEN_PROVIDER_INVALID) {
          invalidateProvider(projectNumber, task)
          if (mayRefreshProvider) {
            requestToken(context, projectNumber, requestHash, promise, false)
            return@addOnFailureListener
          }
        }
        rejectPlayIntegrity(promise, "token generation", "ERR_PLAY_INTEGRITY_TOKEN", error)
      }.addOnCanceledListener {
        promise.reject("ERR_PLAY_INTEGRITY_TOKEN", "Play Integrity token generation was cancelled", null)
      }
    }.addOnFailureListener { error ->
      rejectPlayIntegrity(promise, "provider preparation", "ERR_PLAY_INTEGRITY_PREPARE", error)
    }.addOnCanceledListener {
      promise.reject("ERR_PLAY_INTEGRITY_PREPARE", "Play Integrity provider preparation was cancelled", null)
    }
  }

  override fun definition() = ModuleDefinition {
    Name("DeviceAttestation")

    AsyncFunction("attest") { challenge: String, cloudProjectNumber: String?, promise: Promise ->
      val context = appContext.reactContext
      if (context == null) {
        promise.reject("ERR_PLAY_INTEGRITY_CONTEXT", "Android application context is unavailable", null)
        return@AsyncFunction
      }
      val projectNumber = cloudProjectNumber?.toLongOrNull()
      if (projectNumber == null) {
        promise.reject("ERR_PLAY_INTEGRITY_CONFIG", "Play Integrity cloud project number is missing", null)
        return@AsyncFunction
      }

      val requestHash = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(challenge.toByteArray(StandardCharsets.UTF_8)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
      )
      requestToken(context, projectNumber, requestHash, promise, true)
    }

    AsyncFunction("showIntegrityDialog") { promise: Promise ->
      val context = appContext.reactContext
      val activity = appContext.currentActivity
      val response = lastResponse
      if (context == null || activity == null) {
        promise.reject("ERR_PLAY_INTEGRITY_DIALOG_ACTIVITY", "No foreground activity to show the Play Integrity dialog", null)
        return@AsyncFunction
      }
      if (response == null) {
        promise.reject("ERR_PLAY_INTEGRITY_DIALOG_RESPONSE", "No Play Integrity response to remediate", null)
        return@AsyncFunction
      }
      lastResponse = null
      IntegrityManagerFactory.createStandard(context).showDialog(
        StandardIntegrityManager.StandardIntegrityDialogRequest.builder()
          .setActivity(activity)
          .setTypeCode(IntegrityDialogTypeCode.GET_INTEGRITY)
          .setStandardIntegrityResponse(
            StandardIntegrityManager.StandardIntegrityDialogRequest.StandardIntegrityResponse.TokenResponse(response)
          )
          .build()
      ).addOnSuccessListener { responseCode ->
        promise.resolve(responseCode == IntegrityDialogResponseCode.DIALOG_SUCCESSFUL)
      }.addOnFailureListener { error ->
        promise.reject("ERR_PLAY_INTEGRITY_DIALOG", "Play Integrity dialog failed", error)
      }
    }
  }
}
