package dev.iqooui.charge;

import java.util.Collections;
import java.util.HashSet;
import java.util.Arrays;
import java.util.Set;

public final class ChargePolicyTest {
    private static void check(boolean ok, String label) { if (!ok) throw new AssertionError(label); }
    public static void main(String[] args) {
        Set<String> selected = new HashSet<>(Arrays.asList("com.example.game", "org.example.other"));
        check(ChargePolicy.DEFAULT_PERCENT == 20, "default threshold");
        check(ChargePolicy.thresholdFor(false, false, false, selected, "com.example.game", 20) == -1, "switch off in default mode");
        check(ChargePolicy.thresholdFor(false, true, true, selected, "com.example.game", 20) == -1, "switch off in custom mode");
        check(ChargePolicy.thresholdFor(true, false, false, Collections.emptySet(), "com.example.game", 20) == 20, "stock game without selection");
        check(ChargePolicy.thresholdFor(true, false, false, selected, "com.example.another", 45) == 45, "stock mode ignores saved selections");
        check(ChargePolicy.thresholdFor(true, true, true, Collections.emptySet(), "com.example.game", 20) == -1, "empty custom list");
        check(ChargePolicy.thresholdFor(true, true, true, selected, "com.example.game", 45) == 45, "first app");
        check(ChargePolicy.thresholdFor(true, true, true, selected, "org.example.other", 45) == 45, "second app");
        check(ChargePolicy.thresholdFor(true, true, true, selected, "com.example.game.beta", 20) == -1, "no prefix matches");
        check(ChargePolicy.thresholdFor(true, false, false, selected, null, 20) == -1, "missing app identity");
        check(ChargePolicy.thresholdFor(true, true, false, selected, "com.example.game", 20) == -1, "stock trigger off in custom mode");
        check(ChargePolicy.thresholdFor(true, false, true, selected, "com.example.game", 20) == -1, "custom trigger off in stock mode");
        check(ChargePolicy.onMainDisplay(true, true, 0, 0, 0), "valid task");
        check(!ChargePolicy.onMainDisplay(false, true, 0, 0, 0), "unfocused task");
        check(!ChargePolicy.onMainDisplay(true, false, 0, 0, 0), "stale task");
        check(!ChargePolicy.onMainDisplay(true, true, 1, 0, 0), "secondary display");
        check(!ChargePolicy.onMainDisplay(true, true, 0, 10, 0), "another user task");
        check(!ChargePolicy.validPackage("com.example.game:remote"), "not a process name");
        check(ChargePolicy.sameForeground("com.example.game", "com.example.game"), "same foreground before delayed request");
        check(!ChargePolicy.sameForeground("com.example.game", "com.example.second"), "reject app switch during delay");
        check(!ChargePolicy.sameForeground("com.example.game", ""), "reject cleared foreground during delay");
        check(!ChargePolicy.sameForeground(null, null), "fail closed if both identities are missing");
        check(ChargePolicy.thresholdFor(true, true, true, selected, "com.example.game", 19) == -1, "lower bound");
        check(ChargePolicy.thresholdFor(true, false, false, selected, "com.example.game", 101) == -1, "upper bound");
        check(!ChargePolicy.eligible(44, 100, true, 45), "below custom threshold");
        check(ChargePolicy.eligible(45, 100, true, 45), "equal to custom threshold");
        check(!ChargePolicy.eligible(449, 1000, true, 45), "percent not rounded up");
        check(ChargePolicy.eligible(9, 20, true, 45), "non-100 capacity scale");
        check(!ChargePolicy.eligible(99, 100, true, 100), "100% requires full battery");
        check(ChargePolicy.eligible(100, 100, true, 100), "full battery");
        check(!ChargePolicy.eligible(101, 100, true, 100), "level out of range");
        check(!ChargePolicy.eligible(-1, 100, true, 20), "missing level");
        check(!ChargePolicy.eligible(0, 0, true, 20), "missing scale");
        check(ChargePolicy.eligible(Integer.MAX_VALUE, Integer.MAX_VALUE, true, 100), "no overflow");
        check(!ChargePolicy.eligible(100, 100, false, 20), "battery health still required");
        System.out.println("PASS: application allowlist and battery thresholds");
    }
}
