package net.mirai.dynamicportals.progress;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.mirai.dynamicportals.chat.ProgressNotifier;
import net.mirai.dynamicportals.config.PortalDefinition;
import net.mirai.dynamicportals.config.PortalRules;
import net.mirai.dynamicportals.party.PartyStore;
import net.mirai.dynamicportals.requirements.RequirementEngine;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * Mirrors portal progress as vanilla player tags, so other systems can read it without depending on this mod:
 * FTB Quests stage tasks (FTB Library uses entity tags when no stage mod is installed), vanilla commands
 * ({@code execute if entity @s[tag=dp.minecraft.the_nether.unlocked]}), KubeJS, datapacks.
 *
 * <p>Tag format (":" of every id becomes "."):
 * <ul>
 *   <li>{@code dp.<dimension>.unlocked}: the player may travel to the dimension (same rule as the portal check:
 *       party progress when in a party, individual progress otherwise, bypass included);</li>
 *   <li>{@code dp.<dimension>.<kill|item|adv>.<target>}: that requirement is complete for the player
 *       (again party progress when in a party).</li>
 * </ul>
 *
 * <p>Tags are recomputed from the stored progress, never accumulated: after a reset, a party change or a config
 * edit the stale ones are removed. Only tags this mod added are ever removed (the list lives in the player's
 * persistent data).
 */
public final class ProgressTags {
    public static final String PREFIX = "dp.";
    /** Safety net for changes made outside the progress events (party screen, party data, config edits). */
    public static final int PERIODIC_SYNC_TICKS = 100;

    private ProgressTags() {
    }

    public static String unlockedTag(String dimension) {
        return PREFIX + sanitize(dimension) + ".unlocked";
    }

    public static String requirementTag(String dimension, String type, String targetId) {
        return PREFIX + sanitize(dimension) + "." + type + "." + sanitize(targetId);
    }

    private static String sanitize(String id) {
        return id.replace(':', '.');
    }

    /** Recomputes and applies the tags of one player. */
    public static void sync(ServerPlayer player) {
        Set<String> desired = new LinkedHashSet<>();
        for (PortalDefinition definition : PortalRules.all()) {
            String dimension = definition.destinationDimension();
            RequirementEngine.PortalStatus status = RequirementEngine.evaluateParty(player, definition);
            if (status.newlyUnlocked()) {
                // Only happens when the rules changed under a player who already had everything.
                ProgressNotifier.portalUnlocked(player, dimension);
            }

            Set<String> missing = new HashSet<>();
            for (String entry : status.missingEntries()) {
                // "type|target|current|required"; targets are namespaced ids and never contain "|".
                String[] parts = entry.split("\\|");
                if (parts.length >= 2) {
                    missing.add(parts[0] + "|" + parts[1]);
                }
            }
            for (String entityId : definition.killRequirements().keySet()) {
                if (!missing.contains("kill|" + entityId)) {
                    desired.add(requirementTag(dimension, "kill", entityId));
                }
            }
            for (String itemId : definition.itemRequirements().keySet()) {
                if (!missing.contains("item|" + itemId)) {
                    desired.add(requirementTag(dimension, "item", itemId));
                }
            }
            for (String advancementId : definition.advancementRequirements()) {
                if (!missing.contains("adv|" + advancementId)) {
                    desired.add(requirementTag(dimension, "adv", advancementId));
                }
            }
            if (status.unlocked()) {
                desired.add(unlockedTag(dimension));
            }
        }

        Set<String> previous = ProgressStore.getSyncedTags(player);
        Set<String> current = player.getTags();
        for (String tag : desired) {
            if (!current.contains(tag)) {
                player.addTag(tag);
            }
        }
        for (String tag : previous) {
            if (!desired.contains(tag)) {
                player.removeTag(tag);
            }
        }
        if (!previous.equals(desired)) {
            ProgressStore.setSyncedTags(player, desired);
        }
    }

    /** Syncs the player and every online member of the player's party (party progress is shared). */
    public static void syncWithParty(ServerPlayer player) {
        sync(player);
        UUID partyId = PartyStore.getPlayerParty(player);
        if (partyId == null || player.getServer() == null) {
            return;
        }
        for (UUID memberId : PartyStore.getPartyMembers(player.level(), partyId)) {
            ServerPlayer member = player.getServer().getPlayerList().getPlayer(memberId);
            if (member != null && member != player) {
                sync(member);
            }
        }
    }

    /** Syncs everyone online (config reload). Safe to call before the server exists: then it does nothing. */
    public static void syncAllOnline() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        server.execute(() -> {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                sync(player);
            }
        });
    }
}
