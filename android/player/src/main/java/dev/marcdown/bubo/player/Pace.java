package dev.marcdown.bubo.player;

/** Keeps a live cast close to the sender: plays slightly faster when behind, buffers more after a stall. */
final class Pace {
    static final long START_US = 200_000, MOST_US = 1_000_000, STEP_US = 100_000;

    private long target = START_US;
    private float speed = 1;

    float speed(long aheadUs) {
        if (aheadUs > target + 1_500_000) speed = 1.5f;
        else if (aheadUs > target + 500_000) speed = Math.max(speed, 1.2f);
        else if (aheadUs > target + 150_000) speed = Math.max(speed, 1.08f);
        else if (aheadUs < target + 30_000) speed = 1;
        else if (speed > 1.08f) speed = 1.08f;
        return speed;
    }

    void stalled() { target = Math.min(MOST_US, target + STEP_US); }
}
