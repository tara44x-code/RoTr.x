package com.rottr.android;
public class TestAutoRes {
    static void ck(boolean b, String m) { if (!b) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        String[] modes = RenderRes.resModes(2400, 1504);
        System.out.println(String.join(",", modes));
        ck(RenderRes.autoResDecide("h720", modes, 30, 40, 99, 30) == null, "too few");
        String down = RenderRes.autoResDecide("h720", modes, 200, 40, 98, 180);
        System.out.println("down " + down); ck("h640".equals(down), "down");
        ck(RenderRes.autoResDecide("h720", modes, 200, 59.5, 60, 0) == null, "cap h720");
        ck("h720".equals(RenderRes.autoResDecide("h640", modes, 200, 59.5, 60, 0)), "up");
        ck(RenderRes.autoResDecide("h640", modes, 200, 45, 60, 0) == null, "cpu bound: keep");
        ck(RenderRes.autoResDecide(modes[0], modes, 200, 40, 98, 180) == null, "floor");
        System.out.println("PASS auto-res-v1");
    }
}
