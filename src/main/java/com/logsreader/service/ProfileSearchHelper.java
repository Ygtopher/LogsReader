package com.logsreader.service;

import com.logsreader.model.ServerProfile;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure filtering, grouping, and sorting helpers for navigating large lists of {@link ServerProfile}s.
 */
public final class ProfileSearchHelper {
    public static final String ALL_GROUPS = "All Groups";
    public static final String UNGROUPED = "General";

    private ProfileSearchHelper() {
    }

    /**
     * Sorts favorites first, then most recently connected, then alphabetically by display label.
     */
    public static final Comparator<ServerProfile> PROFILE_COMPARATOR = Comparator
            .comparing(ServerProfile::isFavorite).reversed()
            .thenComparing(Comparator.comparingLong(ServerProfile::getLastConnectedEpochMillis).reversed())
            .thenComparing(ServerProfile::toString, String.CASE_INSENSITIVE_ORDER);

    /**
     * Returns true if {@code profile} matches the text query, group filter, and favorites-only flag.
     */
    public static boolean matches(ServerProfile profile, String query, String groupFilter, boolean favoritesOnly) {
        if (profile == null) {
            return false;
        }
        if (favoritesOnly && !profile.isFavorite()) {
            return false;
        }
        if (groupFilter != null && !groupFilter.isBlank() && !ALL_GROUPS.equals(groupFilter)) {
            String effectiveGroup = effectiveGroupName(profile);
            if (!effectiveGroup.equalsIgnoreCase(groupFilter)) {
                return false;
            }
        }
        if (query == null || query.isBlank()) {
            return true;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        return containsIgnoreCase(profile.getName(), needle)
                || containsIgnoreCase(profile.getHost(), needle)
                || containsIgnoreCase(profile.getUsername(), needle)
                || containsIgnoreCase(profile.getGroup(), needle);
    }

    public static String effectiveGroupName(ServerProfile profile) {
        String g = profile.getGroup();
        return g.isEmpty() ? UNGROUPED : g;
    }

    public static List<String> distinctGroups(List<ServerProfile> profiles) {
        return profiles.stream()
                .map(ProfileSearchHelper::effectiveGroupName)
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private static boolean containsIgnoreCase(String value, String lowerNeedle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }
}
