import { requireOptionalNativeModule } from "expo";

export type DeviceAttestationPayload = {
  token: string;
  deviceModel?: string;
  keyId?: string;
};

export type DeviceAttestationNativeModule = {
  attest(
    challenge: string,
    androidCloudProjectNumber?: string,
  ): Promise<DeviceAttestationPayload>;
  showIntegrityDialog(): Promise<boolean>;
};

export function getDeviceAttestationNativeModule(): DeviceAttestationNativeModule | null {
  return requireOptionalNativeModule<DeviceAttestationNativeModule>("DeviceAttestation");
}
