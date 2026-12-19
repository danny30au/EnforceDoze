package com.akylas.enforcedoze;

/**
 * Immutable display row representing an installed app entry (Valhalla-ready value record).
 */
public record AppsItem(String appName, String appPackageName) {
}