package com.argutus.npcs.logic;

import com.argutus.npcs.model.Town;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** NPCs 1.5.36 (Wave 2 Item 5) seam pins: (a) town factionId re-point sweep, (b) Director claim-first protocol. */
class Cross5SeamsTest {

    private static Town town(String id, String factionId) {
        Town t = new Town();
        t.id = id;
        t.factionId = factionId;
        return t;
    }

    @Test void repointSweepMovesOnlyRetiringTowns() {
        String retiring = UUID.randomUUID().toString();
        String survivor = UUID.randomUUID().toString();
        Town a = town("a", retiring);
        Town b = town("b", retiring);
        Town c = town("c", survivor);
        Town d = town("d", "");
        var res = TownRepoint.repoint(List.of(a, b, c, d), retiring, survivor);
        assertEquals(2, res.repointed());
        assertEquals(List.of("a", "b"), res.townIds());
        assertEquals(survivor, a.factionId);
        assertEquals(survivor, b.factionId);
        assertEquals(survivor, c.factionId);
        assertEquals("", d.factionId); // free villages are never swept
        // Idempotent: a second sweep finds nothing.
        assertEquals(0, TownRepoint.repoint(List.of(a, b, c, d), retiring, survivor).repointed());
        // Degenerate inputs refuse quietly.
        assertEquals(0, TownRepoint.repoint(List.of(a), retiring, retiring).repointed());
        assertEquals(0, TownRepoint.repoint(List.of(a), "", survivor).repointed());
    }

    @Test void directorClaimGateRefusesWhenSeamDown() {
        UUID faction = UUID.randomUUID();
        // No judge at all (seam absent) -> refuse.
        assertEquals(DirectorClaimGate.Verdict.REFUSE_SEAM_DOWN,
                DirectorClaimGate.judge(null, faction, "claim:x", "1"));
        // Judge present but the fresh read fails -> refuse-don't-guess.
        DirectorClaimGate.SharedFactionJudge down = new DirectorClaimGate.SharedFactionJudge() {
            @Override public boolean judgeFresh(UUID f) { return false; }
            @Override public boolean claimGlobalAct(UUID f, String a, String d) { return true; }
        };
        assertEquals(DirectorClaimGate.Verdict.REFUSE_SEAM_DOWN,
                DirectorClaimGate.judge(down, faction, "claim:x", "1"));
        // Judge throwing -> refuse, never an exception escaping into the Director.
        DirectorClaimGate.SharedFactionJudge throwing = new DirectorClaimGate.SharedFactionJudge() {
            @Override public boolean judgeFresh(UUID f) { throw new IllegalStateException("seam down"); }
            @Override public boolean claimGlobalAct(UUID f, String a, String d) { return true; }
        };
        assertEquals(DirectorClaimGate.Verdict.REFUSE_SEAM_DOWN,
                DirectorClaimGate.judge(throwing, faction, "claim:x", "1"));
        // Fresh + claim won -> proceed; fresh + already claimed -> refuse.
        DirectorClaimGate.SharedFactionJudge won = new DirectorClaimGate.SharedFactionJudge() {
            @Override public boolean judgeFresh(UUID f) { return true; }
            @Override public boolean claimGlobalAct(UUID f, String a, String d) { return true; }
        };
        assertEquals(DirectorClaimGate.Verdict.PROCEED,
                DirectorClaimGate.judge(won, faction, "claim:x", "1"));
        DirectorClaimGate.SharedFactionJudge lost = new DirectorClaimGate.SharedFactionJudge() {
            @Override public boolean judgeFresh(UUID f) { return true; }
            @Override public boolean claimGlobalAct(UUID f, String a, String d) { return false; }
        };
        assertEquals(DirectorClaimGate.Verdict.REFUSE_ALREADY_CLAIMED,
                DirectorClaimGate.judge(lost, faction, "claim:x", "1"));
    }

    /** The NPCs-side seam surface the merge tooling calls exists with the exact shape. */
    @Test void repointSeamSurfaceExists() throws Exception {
        var m = com.argutus.npcs.NpcManager.class.getMethod("repointTownFaction", String.class, String.class);
        assertEquals(int.class, m.getReturnType());
        var judge = com.argutus.npcs.hook.FactionsHook.class.getMethod("directorJudge");
        assertEquals(DirectorClaimGate.SharedFactionJudge.class, judge.getReturnType());
    }
}
