package jp.ac.shibaura_it.application.control;

import jp.ac.shibaura_it.application.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RoleControlTest {

    @Test
    @DisplayName("assignRoles_4人に A〜D を1つずつ割り振る（E はない）")
    void assignsAtoD() {
        for (int seed = 0; seed < 20; seed++) {
            List<Player> players = List.of(new Player("a"), new Player("b"), new Player("c"), new Player("d"));
            new RoleControl(new Random(seed)).assignRoles(players);

            Set<String> roles = new HashSet<>();
            players.forEach(p -> roles.add(p.getRole()));
            assertEquals(Set.of("A", "B", "C", "D"), roles);
        }
    }

    @Test
    @DisplayName("assignRoles_役職の種類より多い人数は割り振れない")
    void tooManyPlayers() {
        List<Player> players = List.of(new Player("a"), new Player("b"), new Player("c"), new Player("d"),
                new Player("e"));

        assertThrows(IllegalArgumentException.class, () -> new RoleControl(new Random(0)).assignRoles(players));
    }

    @Test
    void roleDDescriptionExplainsPrivateRevealWithoutSelection() {
        assertEquals("上がっていない他のプレイヤーからランダムに1人の手札を自分だけが見る（カード選択は不要）",
                RoleControl.describe("D"));
    }

    @Test
    @DisplayName("describe_E の説明はない")
    void noDescriptionForE() {
        assertEquals("", RoleControl.describe("E"));
        assertFalse(RoleControl.describe("A").isEmpty());
    }
}
