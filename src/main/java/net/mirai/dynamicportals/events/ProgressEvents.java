package net.mirai.dynamicportals.events;

import net.mirai.dynamicportals.chat.ProgressNotifier;
import net.mirai.dynamicportals.config.PortalDefinition;
import net.mirai.dynamicportals.config.PortalRules;
import net.mirai.dynamicportals.party.PartyStore;
import net.mirai.dynamicportals.progress.ProgressStore;
import net.mirai.dynamicportals.progress.ProgressTags;
import net.mirai.dynamicportals.requirements.RequirementEngine;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.player.AdvancementEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

public class ProgressEvents {
    @SubscribeEvent
    public void onKill(LivingDeathEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(event.getEntity().getType()).toString();

        boolean counted = false;
        for (PortalDefinition definition : PortalRules.all()) {
            Integer required = definition.killRequirements().get(entityId);
            if (required == null) {
                continue;
            }
            counted = true;

            UUID partyId = PartyStore.getPlayerParty(player);
            int current = ProgressStore.addKill(player, definition.destinationDimension(), entityId, 1);
            completeRequirementIfNeeded(player, definition.destinationDimension(), "kill", entityId, current, required, partyId == null);
            if (partyId != null) {
                int partyCurrent = PartyStore.addPartyKill(player, partyId, definition.destinationDimension(), entityId, 1);
                completePartyRequirementIfNeeded(player, partyId, definition.destinationDimension(), "kill", entityId, partyCurrent, required);
            }
            unlockPortalIfReady(player, definition);
        }
        if (counted) {
            ProgressTags.syncWithParty(player);
        }
    }

    @SubscribeEvent
    public void onItemTrackingTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        if (player.tickCount % 20 != 0) {
            return;
        }

        boolean counted = false;
        for (PortalDefinition definition : PortalRules.all()) {
            for (var entry : definition.itemRequirements().entrySet()) {
                String itemId = entry.getKey();
                Integer required = entry.getValue();

                int inventoryCount = countInInventory(player.getInventory(), itemId);
                int snapshot = ProgressStore.getInventorySnapshot(player, itemId);
                if (inventoryCount > snapshot) {
                    counted = true;
                    int gained = inventoryCount - snapshot;
                    UUID partyId = PartyStore.getPlayerParty(player);
                    int current = ProgressStore.addItem(player, definition.destinationDimension(), itemId, gained);
                    completeRequirementIfNeeded(player, definition.destinationDimension(), "item", itemId, current, required, partyId == null);
                    if (partyId != null) {
                        int partyCurrent = PartyStore.addPartyItem(player, partyId, definition.destinationDimension(), itemId, gained);
                        completePartyRequirementIfNeeded(player, partyId, definition.destinationDimension(), "item", itemId, partyCurrent, required);
                    }
                    unlockPortalIfReady(player, definition);
                }
                ProgressStore.setInventorySnapshot(player, itemId, inventoryCount);
            }
        }
        if (counted) {
            ProgressTags.syncWithParty(player);
        } else if (player.tickCount % ProgressTags.PERIODIC_SYNC_TICKS == 0) {
            ProgressTags.sync(player);
        }
    }

    @SubscribeEvent
    public void onAdvancement(AdvancementEvent.AdvancementEarnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        String advancementId = event.getAdvancement().id().toString();

        boolean counted = false;
        for (PortalDefinition definition : PortalRules.all()) {
            if (!definition.advancementRequirements().contains(advancementId)) {
                continue;
            }

            boolean firstTime = ProgressStore.markAdvancement(player, definition.destinationDimension(), advancementId);
            if (!firstTime) {
                continue;
            }
            counted = true;

            UUID partyId = PartyStore.getPlayerParty(player);
            completeRequirementIfNeeded(player, definition.destinationDimension(), "adv", advancementId, 1, 1, partyId == null);
            if (partyId != null && PartyStore.markPartyAdvancement(player, partyId, definition.destinationDimension(), advancementId)) {
                completePartyRequirementIfNeeded(player, partyId, definition.destinationDimension(), "adv", advancementId, 1, 1);
            }
            unlockPortalIfReady(player, definition);
        }
        if (counted) {
            ProgressTags.syncWithParty(player);
        }
    }

    @SubscribeEvent
    public void onBypassItemRightClick(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        ItemStack stack = event.getItemStack();
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();

        for (PortalDefinition definition : PortalRules.all()) {
            if (!RequirementEngine.isBypassItem(definition, itemId)) {
                continue;
            }

            // Food/drink items should use the consumption event path; this handler is for instant-use bypass items.
            if (!isInstantBypassItem(stack)) {
                return;
            }

            boolean newlyUnlocked = ProgressStore.markPortalUnlocked(player, definition.destinationDimension());
            if (newlyUnlocked) {
                ProgressStore.markPortalBypassUnlocked(player, definition.destinationDimension());
                if (!player.getAbilities().instabuild) {
                    stack.shrink(1);
                }
                ProgressNotifier.bypassUnlocked(player, definition.destinationDimension(), itemId);
                ProgressTags.sync(player);
                event.setCancellationResult(InteractionResult.SUCCESS);
                event.setCanceled(true);
            }
            return;
        }
    }

    @SubscribeEvent
    public void onItemConsumed(LivingEntityUseItemEvent.Finish event) {
        LivingEntity entity = event.getEntity();
        if (!(entity instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        String itemId = BuiltInRegistries.ITEM.getKey(event.getItem().getItem()).toString();
        for (PortalDefinition definition : PortalRules.all()) {
            if (!RequirementEngine.isBypassItem(definition, itemId)) {
                continue;
            }

            boolean newlyUnlocked = ProgressStore.markPortalUnlocked(player, definition.destinationDimension());
            if (newlyUnlocked) {
                ProgressStore.markPortalBypassUnlocked(player, definition.destinationDimension());
                ProgressNotifier.bypassUnlocked(player, definition.destinationDimension(), itemId);
                ProgressTags.sync(player);
            }
        }
    }

    @SubscribeEvent
    public void onTravelToDimension(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide) {
            return;
        }

        String destination = event.getDimension().location().toString();
        PortalDefinition definition = PortalRules.byDimension(destination);
        if (definition == null) {
            return;
        }

        // Use party-aware evaluation if player is in a party, otherwise individual evaluation
        RequirementEngine.PortalStatus status = RequirementEngine.evaluateParty(player, definition);
        if (status.unlocked()) {
            if (status.newlyUnlocked()) {
                ProgressNotifier.portalUnlocked(player, destination);
            }
            return;
        }

        event.setCanceled(true);
        ProgressNotifier.portalBlocked(player, destination);
    }

    @SubscribeEvent
    public void onPlayerClone(PlayerEvent.Clone event) {
        if (!(event.getOriginal() instanceof ServerPlayer original) || !(event.getEntity() instanceof ServerPlayer clone)) {
            return;
        }
        ProgressStore.copyForClone(original, clone);
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ProgressTags.sync(player);
        }
    }

    @SubscribeEvent
    public void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ProgressTags.sync(player);
        }
    }

    private static void unlockPortalIfReady(ServerPlayer player, PortalDefinition definition) {
        RequirementEngine.PortalStatus status = RequirementEngine.evaluate(player, definition);
        if (status.newlyUnlocked()) {
            ProgressNotifier.portalUnlocked(player, definition.destinationDimension());
        }
    }

    private static void completeRequirementIfNeeded(
        ServerPlayer player,
        String dimension,
        String type,
        String targetId,
        int current,
        int required,
        boolean notify
    ) {
        if (current < required) {
            return;
        }

        String key = type + "|" + dimension + "|" + targetId;
        if (ProgressStore.isRequirementCompleted(player, key)) {
            return;
        }

        ProgressStore.markRequirementCompleted(player, key);
        if (notify) {
            ProgressNotifier.requirementCompleted(player, dimension, type, targetId);
        }
    }

    private static void completePartyRequirementIfNeeded(
        ServerPlayer player,
        UUID partyId,
        String dimension,
        String type,
        String targetId,
        int current,
        int required
    ) {
        if (current < required) {
            return;
        }

        String key = type + "|" + dimension + "|" + targetId;
        if (PartyStore.isPartyRequirementCompleted(player, partyId, key)) {
            return;
        }

        PartyStore.markPartyRequirementCompleted(player, partyId, key);
        ProgressNotifier.requirementCompleted(player, dimension, type, targetId);
    }

    private static int countInInventory(Inventory inventory, String itemId) {
        int total = 0;
        for (ItemStack stack : inventory.items) {
            if (stack.isEmpty()) {
                continue;
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key != null && itemId.equals(key.toString())) {
                total += stack.getCount();
            }
        }
        for (ItemStack stack : inventory.offhand) {
            if (stack.isEmpty()) {
                continue;
            }
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (key != null && itemId.equals(key.toString())) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static boolean isInstantBypassItem(ItemStack stack) {
        UseAnim useAnim = stack.getUseAnimation();
        return useAnim != UseAnim.EAT && useAnim != UseAnim.DRINK;
    }
}
