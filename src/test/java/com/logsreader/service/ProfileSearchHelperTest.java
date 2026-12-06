package com.logsreader.service;

import com.logsreader.model.AuthType;
import com.logsreader.model.ServerProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileSearchHelperTest {

    @Test
    void filtersByQueryGroupAndFavorites() {
        ServerProfile prod = new ServerProfile("API Prod", "10.0.1.10", 22, "ubuntu", AuthType.SSH_KEY);
        prod.setGroup("Production");
        prod.setFavorite(true);

        ServerProfile staging = new ServerProfile("Web Staging", "10.0.2.20", 22, "deploy", AuthType.PASSWORD);
        staging.setGroup("Staging");

        assertTrue(ProfileSearchHelper.matches(prod, "10.0.1", ProfileSearchHelper.ALL_GROUPS, false));
        assertFalse(ProfileSearchHelper.matches(staging, "10.0.1", ProfileSearchHelper.ALL_GROUPS, false));

        assertTrue(ProfileSearchHelper.matches(prod, "", "Production", false));
        assertFalse(ProfileSearchHelper.matches(staging, "", "Production", false));

        assertTrue(ProfileSearchHelper.matches(prod, "", ProfileSearchHelper.ALL_GROUPS, true));
        assertFalse(ProfileSearchHelper.matches(staging, "", ProfileSearchHelper.ALL_GROUPS, true));
    }

    @Test
    void sortsFavoritesThenMostRecentThenAlphabetical() {
        ServerProfile older = new ServerProfile("Alpha", "10.0.0.1", 22, "u", AuthType.PASSWORD);
        older.setLastConnectedEpochMillis(100);

        ServerProfile recent = new ServerProfile("Zeta", "10.0.0.2", 22, "u", AuthType.PASSWORD);
        recent.setLastConnectedEpochMillis(500);

        ServerProfile fav = new ServerProfile("Mid", "10.0.0.3", 22, "u", AuthType.PASSWORD);
        fav.setFavorite(true);
        fav.setLastConnectedEpochMillis(50);

        List<ServerProfile> sorted = List.of(older, recent, fav).stream()
                .sorted(ProfileSearchHelper.PROFILE_COMPARATOR)
                .toList();

        assertEquals(List.of(fav, recent, older), sorted);
        assertEquals(List.of(ProfileSearchHelper.UNGROUPED), ProfileSearchHelper.distinctGroups(List.of(older)));
    }
}
