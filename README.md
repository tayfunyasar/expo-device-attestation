# expo-device-attestation

Expo module for device attestation:

- iOS: Apple App Attest
- Android: Google Play Integrity Standard requests, including the Play Integrity remediation dialog

The module returns platform tokens and metadata; your backend verifies them with Apple's and Google's APIs.

## Installation

```sh
npx expo install expo-device-attestation
```

## Configuration

Enable the App Attest capability on your iOS App ID. Add the config plugin:

```json
{
  "expo": {
    "plugins": [
      ["expo-device-attestation", { "appAttestEnvironment": "production" }]
    ]
  }
}
```

Use `"development"` for locally signed builds and `"production"` for TestFlight and App Store builds.

Android requires the Google Cloud project number linked to the app in Play Console.

## Usage

```ts
import { getDeviceAttestationNativeModule } from "expo-device-attestation";

const attestation = getDeviceAttestationNativeModule();
if (attestation === null) return;

const payload = await attestation.attest(challenge, androidCloudProjectNumber);
// payload: { token, deviceModel?, keyId? } — send to your backend

if (await attestation.showIntegrityDialog()) {
  // Retry with a fresh challenge after Play Integrity remediation
}
```

## API

- `getDeviceAttestationNativeModule(): DeviceAttestationNativeModule | null`
- `attest(challenge: string, androidCloudProjectNumber?: string): Promise<DeviceAttestationPayload>`
- `showIntegrityDialog(): Promise<boolean>` (Android only; a caller must never call it on iOS)

## Error codes

- iOS: `ERR_APP_ATTEST_SERVER_UNAVAILABLE`, `ERR_APP_ATTEST_FEATURE_UNSUPPORTED`, `ERR_APP_ATTEST_INVALID_KEY`, `ERR_APP_ATTEST_INVALID_INPUT`, `ERR_APP_ATTEST_UNKNOWN_SYSTEM_FAILURE`, `ERR_APP_ATTEST_UNSUPPORTED`, `ERR_APP_ATTEST_KEY`, `ERR_APP_ATTEST_TOKEN`
- Android: `ERR_PLAY_INTEGRITY_*` codes mirroring Google Play Integrity standard error codes, plus `ERR_PLAY_INTEGRITY_CONFIG`, `ERR_PLAY_INTEGRITY_CONTEXT`, `ERR_PLAY_INTEGRITY_DIALOG_ACTIVITY`, `ERR_PLAY_INTEGRITY_DIALOG_RESPONSE`, `ERR_PLAY_INTEGRITY_DIALOG`

## License

MIT
