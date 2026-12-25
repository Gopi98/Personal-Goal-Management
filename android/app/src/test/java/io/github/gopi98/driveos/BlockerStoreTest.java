package io.github.gopi98.driveos;

import org.junit.Test;
import static org.junit.Assert.*;

public class BlockerStoreTest {

    @Test
    public void lockedPackageBlocksWhenNoBreakOrPassActive() {
        long now = 1_000_000L;
        assertTrue(BlockerStore.shouldBlockPackage(true, true, 0L, 0L, now));
        assertTrue(BlockerStore.shouldBlockPackage(true, true, now - 1L, now - 500L, now));
    }

    @Test
    public void lockedPackageAllowsDuringGlobalVaultBreakAndRelocksAtExpiry() {
        long start = 1_000_000L;
        long oneMinEnd = start + 60_000L;

        // During 1-minute break -> allowed
        assertFalse(BlockerStore.shouldBlockPackage(true, true, oneMinEnd, 0L, start + 30_000L));
        // Exactly at 1-minute expiration -> re-locked!
        assertTrue(BlockerStore.shouldBlockPackage(true, true, oneMinEnd, 0L, oneMinEnd));
        // After 1-minute expiration -> re-locked!
        assertTrue(BlockerStore.shouldBlockPackage(true, true, oneMinEnd, 0L, oneMinEnd + 1_000L));
    }

    @Test
    public void lockedPackageAllowsDuringTempPassAndRelocksAtExpiry() {
        long start = 2_000_000L;
        long passEnd = start + 60_000L;

        assertFalse(BlockerStore.shouldBlockPackage(true, true, 0L, passEnd, start + 15_000L));
        assertTrue(BlockerStore.shouldBlockPackage(true, true, 0L, passEnd, passEnd));
    }

    @Test
    public void disabledShieldOrUnlockedAppNeverBlocks() {
        long now = 3_000_000L;
        assertFalse(BlockerStore.shouldBlockPackage(false, true, 0L, 0L, now));
        assertFalse(BlockerStore.shouldBlockPackage(true, false, 0L, 0L, now));
    }

    @Test
    public void transientSystemAndOnePlusPackagesAreIgnored() {
        assertTrue(BlockerStore.isTransientIgnoredPackage("com.android.systemui"));
        assertTrue(BlockerStore.isTransientIgnoredPackage("com.oplus.screenshot"));
        assertTrue(BlockerStore.isTransientIgnoredPackage("com.google.android.inputmethod.latin"));
        assertFalse(BlockerStore.isTransientIgnoredPackage("com.instagram.android"));
        assertFalse(BlockerStore.isTransientIgnoredPackage("com.google.android.youtube"));
    }
}
