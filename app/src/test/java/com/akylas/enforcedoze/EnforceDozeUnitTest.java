package com.akylas.enforcedoze;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EnforceDozeUnitTest {

    @Test
    public void isValidPackageName_acceptsValidAndRejectsInjection() {
        assertTrue(Utils.isValidPackageName("com.akylas.enforcedoze"));
        assertTrue(Utils.isValidPackageName("org.example.app_123"));
        assertFalse(Utils.isValidPackageName(null));
        assertFalse(Utils.isValidPackageName(""));
        assertFalse(Utils.isValidPackageName("singleword"));
        assertFalse(Utils.isValidPackageName("com.example; rm -rf /"));
        assertFalse(Utils.isValidPackageName("com.example && id"));
        assertFalse(Utils.isValidPackageName("com.example$(whoami)"));
        assertFalse(Utils.isValidPackageName("com.example`id`"));
        assertFalse(Utils.isValidPackageName("1invalid.pkg"));
    }

    @Test
    public void settingKeyResolution_handlesCanonicalAndLegacyAliases() {
        assertEquals("disableMotionSensors", Utils.resolveSettingKey("enableSensors"));
        assertEquals("autoRotateAndBrightnessFix", Utils.resolveSettingKey("useAutoRotateAndBrightnessFix"));
        assertEquals("turnOffDataInDoze", Utils.resolveSettingKey("turnOffDataInDoze"));
        assertNull(Utils.resolveSettingKey(null));

        assertTrue(Utils.doesSettingExist("disableMotionSensors"));
        assertTrue(Utils.doesSettingExist("enableSensors"));
        assertTrue(Utils.doesSettingExist("autoRotateAndBrightnessFix"));
        assertTrue(Utils.doesSettingExist("useAutoRotateAndBrightnessFix"));
        assertTrue(Utils.doesSettingExist("dozeEnterDelay"));
        assertFalse(Utils.doesSettingExist("nonExistentSetting"));
        assertFalse(Utils.doesSettingExist(null));
    }

    @Test
    public void diffInMins_computesMinutesCorrectly() {
        assertEquals(0, Utils.diffInMins(1_000L, 59_000L));
        assertEquals(1, Utils.diffInMins(0L, 60_000L));
        assertEquals(90, Utils.diffInMins(1_000_000L, 1_000_000L + 90L * 60_000L));
    }

    @Test
    public void customDozePeriod_parsesAndHandlesOvernightWindows() {
        CustomDozePeriod daytime = CustomDozePeriod.parse("09:00-17:30");
        assertNotNull(daytime);
        assertTrue(daytime.containsMinute(9 * 60));
        assertTrue(daytime.containsMinute(12 * 60));
        assertFalse(daytime.containsMinute(17 * 60 + 30));
        assertFalse(daytime.containsMinute(8 * 60 + 59));

        CustomDozePeriod overnight = CustomDozePeriod.parse("22:00-07:00");
        assertNotNull(overnight);
        assertTrue(overnight.containsMinute(22 * 60));
        assertTrue(overnight.containsMinute(23 * 60 + 59));
        assertTrue(overnight.containsMinute(0));
        assertTrue(overnight.containsMinute(6 * 60 + 59));
        assertFalse(overnight.containsMinute(7 * 60));
        assertFalse(overnight.containsMinute(15 * 60));

        assertNull(CustomDozePeriod.parse(null));
        assertNull(CustomDozePeriod.parse("bad"));
        assertNull(CustomDozePeriod.parse("10:00-10:00"));
        assertNull(CustomDozePeriod.parse("25:00-07:00"));
        assertNull(CustomDozePeriod.parse("22:60-07:00"));
    }

    @Test
    public void batteryConsumptionItem_parsesValidAndRejectsMalformed() {
        BatteryConsumptionItem item = BatteryConsumptionItem.parse("1700000000000,85.5,ENTER");
        assertNotNull(item);
        assertEquals(1700000000000L, item.timestampMs());
        assertEquals(85.5f, item.batteryLevel(), 0.001f);
        assertEquals("ENTER", item.eventType());

        assertNull(BatteryConsumptionItem.parse(null));
        assertNull(BatteryConsumptionItem.parse(""));
        assertNull(BatteryConsumptionItem.parse("1700000000000,85"));
        assertNull(BatteryConsumptionItem.parse("notanumber,85.0,EXIT"));
        assertNull(BatteryConsumptionItem.parse("1700000000000,badfloat,EXIT"));
    }

    @Test
    public void dozeTunableParsing_fallsBackOnInvalidOrNegativeValues() {
        assertEquals(300000L, DozeTunableHandler.parseLongOrDefault("300000", 10L));
        assertEquals(10L, DozeTunableHandler.parseLongOrDefault("-5", 10L));
        assertEquals(10L, DozeTunableHandler.parseLongOrDefault("abc", 10L));
        assertEquals(10L, DozeTunableHandler.parseLongOrDefault(" ", 10L));
        assertEquals(10L, DozeTunableHandler.parseLongOrDefault(null, 10L));

        assertEquals(2.5f, DozeTunableHandler.parseFloatOrDefault("2.5", 2f), 0.0001f);
        assertEquals(2f, DozeTunableHandler.parseFloatOrDefault("-1.5", 2f), 0.0001f);
        assertEquals(2f, DozeTunableHandler.parseFloatOrDefault("NaN", 2f), 0.0001f);
        assertEquals(2f, DozeTunableHandler.parseFloatOrDefault("Infinity", 2f), 0.0001f);
        assertEquals(2f, DozeTunableHandler.parseFloatOrDefault("bad", 2f), 0.0001f);
    }

    @Test
    public void parseDeviceIdleStateString_detectsStatesAndFallbacks() {
        assertEquals("IDLE_MAINTENANCE",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=IDLE_MAINTENANCE mLightState=ACTIVE"), false));
        assertEquals("IDLE",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=IDLE"), false));
        assertEquals("IDLE_FUTURE",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=IDLE_FUTURE mLightState=IDLE"), false));
        assertEquals("QUICK_DOZE_DELAY",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=QUICK_DOZE_DELAY"), false));
        assertEquals("IDLE_PENDING",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=IDLE_PENDING"), false));
        assertEquals("ACTIVE",
                ForceDozeService.parseDeviceIdleStateString(List.of("  mState=ACTIVE"), true));
        assertEquals("ACTIVE",
                ForceDozeService.parseDeviceIdleStateString(List.of(
                        "  Settings:",
                        "  mLightState=IDLE",
                        "  mState=ACTIVE mLightEnabled=true"), true));
        assertEquals("IDLE",
                ForceDozeService.parseDeviceIdleStateString(List.of(), true));
        assertEquals("ACTIVE",
                ForceDozeService.parseDeviceIdleStateString(null, false));
    }

    @Test
    public void parseStrictBoolean_acceptsOnlyBooleanLiterals() {
        assertEquals(Boolean.TRUE, Utils.parseStrictBoolean("true"));
        assertEquals(Boolean.TRUE, Utils.parseStrictBoolean("TRUE"));
        assertEquals(Boolean.FALSE, Utils.parseStrictBoolean(" false "));
        assertNull(Utils.parseStrictBoolean("yes"));
        assertNull(Utils.parseStrictBoolean("1"));
        assertNull(Utils.parseStrictBoolean(""));
        assertNull(Utils.parseStrictBoolean(null));
    }

    @Test
    public void parseValidatedDelaySeconds_enforcesBoundsAndRejectsInvalid() {
        assertEquals(Integer.valueOf(0), Utils.parseValidatedDelaySeconds("0"));
        assertEquals(Integer.valueOf(1800), Utils.parseValidatedDelaySeconds("1800"));
        assertEquals(Integer.valueOf(30), Utils.parseValidatedDelaySeconds(" 30 "));
        assertNull(Utils.parseValidatedDelaySeconds("-1"));
        assertNull(Utils.parseValidatedDelaySeconds("1801"));
        assertNull(Utils.parseValidatedDelaySeconds("abc"));
        assertNull(Utils.parseValidatedDelaySeconds(null));
    }

    @Test
    public void parseFocusedAppFromLines_skipsNullCurrentFocusAndFindsResumedActivity() {
        assertEquals("com.example.app", ForceDozeService.parseFocusedAppFromLines(List.of(
                "  mCurrentFocus=null",
                "  mResumedActivity: ActivityRecord{a1b2c3d u0 com.example.app/.MainActivity t42}")));
        assertEquals("", ForceDozeService.parseFocusedAppFromLines(List.of(
                "  mCurrentFocus=null",
                "  mFocusedApp=null")));
        assertEquals("", ForceDozeService.parseFocusedAppFromLines(List.of()));
        assertEquals("", ForceDozeService.parseFocusedAppFromLines(null));
    }
}
