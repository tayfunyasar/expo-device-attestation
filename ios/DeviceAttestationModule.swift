import CryptoKit
import DeviceCheck
import ExpoModulesCore

private func rejectAppAttest(_ promise: Promise, stage: String, stageCode: String, error: Error?) {
  guard let error else {
    promise.reject(stageCode, "App Attest \(stage) failed")
    return
  }
  let nsError = error as NSError
  let detail = "App Attest \(stage) failed (\(nsError.domain) \(nsError.code))"
  guard let dcError = error as? DCError else {
    promise.reject(stageCode, detail)
    return
  }
  switch dcError.code {
  case .serverUnavailable:
    promise.reject("ERR_APP_ATTEST_SERVER_UNAVAILABLE", detail)
  case .featureUnsupported:
    promise.reject("ERR_APP_ATTEST_FEATURE_UNSUPPORTED", detail)
  case .invalidKey:
    promise.reject("ERR_APP_ATTEST_INVALID_KEY", detail)
  case .invalidInput:
    promise.reject("ERR_APP_ATTEST_INVALID_INPUT", detail)
  case .unknownSystemFailure:
    promise.reject("ERR_APP_ATTEST_UNKNOWN_SYSTEM_FAILURE", detail)
  @unknown default:
    promise.reject(stageCode, detail)
  }
}

public final class DeviceAttestationModule: Module {
  public func definition() -> ModuleDefinition {
    Name("DeviceAttestation")

    AsyncFunction("attest") { (challenge: String, _: String?, promise: Promise) in
      let service = DCAppAttestService.shared
      guard service.isSupported else {
        promise.reject("ERR_APP_ATTEST_UNSUPPORTED", "App Attest is unavailable on this device")
        return
      }

      let clientDataHash = Data(SHA256.hash(data: Data(challenge.utf8)))
      service.generateKey { keyId, keyError in
        guard let keyId else {
          rejectAppAttest(promise, stage: "key generation", stageCode: "ERR_APP_ATTEST_KEY", error: keyError)
          return
        }
        service.attestKey(keyId, clientDataHash: clientDataHash) { attestationObject, error in
          guard let attestationObject else {
            rejectAppAttest(promise, stage: "token generation", stageCode: "ERR_APP_ATTEST_TOKEN", error: error)
            return
          }
          promise.resolve([
            "token": attestationObject.base64EncodedString(),
            "keyId": keyId
          ])
        }
      }
    }
  }
}
