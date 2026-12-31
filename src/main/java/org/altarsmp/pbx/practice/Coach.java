package org.altarsmp.pbx.practice;

/** One piece of advice after a drill, picked from what actually went wrong. */
final class Coach {
    private Coach() {
    }

    static String tip(Drill drill, int hits, int swings, int crits, int combo, int hitsTaken, double dealt, double taken, double reach, int blocked) {
        double accuracy = swings <= 0 ? 1 : hits / (double) swings;
        switch (drill) {
            case RETOTEM -> {
                return "Keep a totem on a hotbar slot you can press without moving your hand, then swap it with F.";
            }
            case ARROWS -> {
                return hitsTaken > 6 ? "Change direction when you see the bow come up, not when the arrow is already flying."
                        : "Good dodging. Try it with a harder bot, or sprint-jump past the archers.";
            }
            case RUNNER -> {
                return "Cut the corner instead of following the trail, and save your pearl for the moment after theirs.";
            }
            case SHIELD -> {
                return blocked > hits ? "You are swinging into the shield a lot. Wait for the axe to charge fully, one hit breaks it."
                        : "Swap to the sword right after the shield drops: that is your free combo.";
            }
            case MACE -> {
                return "Damage grows with every block you fall. Use the wind charge at the top of a jump, not on the ground.";
            }
            default -> {
            }
        }
        if (hits < 3) return "Get closer before you swing. Most misses happen because the first hit is thrown too early.";
        if (accuracy < 0.45) return "Less than half your swings hit. Slow down and let the crosshair settle before each click.";
        if (reach > 0 && reach < 1.9) return "You fight very close. Step back after each hit so they stay at the edge of their reach.";
        if (combo < 4) return "Tap W between hits: letting go of sprint for a moment resets the knockback and keeps them away.";
        if (crits * 4 < hits) return "Few of your hits are crits. When they are knocked up, jump and hit on the way down.";
        if (taken > dealt) return "You trade evenly or worse. Let them swing first, step out of it, then hit back.";
        return "Solid. Turn the difficulty up one step.";
    }
}
