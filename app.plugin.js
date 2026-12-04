"use strict";

const { withEntitlementsPlist } = require("expo/config-plugins");

module.exports = (config, options = {}) =>
  withEntitlementsPlist(config, (entitlementsConfig) => {
    entitlementsConfig.modResults["com.apple.developer.devicecheck.appattest-environment"] =
      options.appAttestEnvironment === "production" ? "production" : "development";
    return entitlementsConfig;
  });
