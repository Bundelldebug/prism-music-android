package com.oneuibook.prism;

import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.manipulation.Filter;
import org.junit.runner.notification.Failure;

/**
 * Runs one share of PrismUiTest: ShardRunner &lt;index&gt; &lt;count&gt; [part of a test name].
 * The longest test, which takes as long as all the others of a share together, has share 0 to itself.
 */
public final class ShardRunner {
    private static final String LONGEST = "deviceMusicAndPlayerStyles";

    public static void main(String[] args) {
        int index = Integer.parseInt(args[0]), count = Integer.parseInt(args[1]);
        String only = args.length > 2 ? args[2] : "";
        java.util.List<String> names = new java.util.ArrayList<>();
        for (java.lang.reflect.Method m : PrismUiTest.class.getMethods())
            if (m.isAnnotationPresent(org.junit.Test.class) && m.getName().contains(only)) names.add(m.getName());
        java.util.Collections.sort(names);
        java.util.Set<String> mine = new java.util.HashSet<>();
        if (count > 1 && names.size() > count && names.remove(LONGEST)) {
            if (index == 0) mine.add(LONGEST);
            index--;
            count--;
        }
        if (index >= 0) for (int i = index; i < names.size(); i += count) mine.add(names.get(i));
        if (mine.isEmpty()) { System.out.println("OK 0"); System.exit(0); }
        long t0 = System.currentTimeMillis();
        Result r = new JUnitCore().run(Request.aClass(PrismUiTest.class).filterWith(new Filter() {
            @Override public boolean shouldRun(Description d) {
                if (!d.isTest()) return true;
                String n = d.getMethodName();
                int cut = n.indexOf('[');
                return mine.contains(cut < 0 ? n : n.substring(0, cut));
            }
            @Override public String describe() { return "shard"; }
        }));
        for (Failure f : r.getFailures()) {
            System.out.println("FAIL " + f.getTestHeader());
            for (String line : f.getTrace().split("\n", 14)) System.out.println("  " + line.trim());
        }
        System.out.println((r.wasSuccessful() ? "OK " : "RUN ") + r.getRunCount() + " tests, " + r.getFailureCount() + " failed, "
                + (System.currentTimeMillis() - t0) / 1000 + " s");
        System.exit(r.wasSuccessful() && r.getRunCount() == mine.size() ? 0 : 1);
    }
}
