package dev.mine3d.adapter;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.mine3d.body.ArmorCandidate;
import dev.mine3d.body.BestArmorSelector;
import dev.mine3d.body.BestToolSelector;
import dev.mine3d.body.ToolCandidate;
import dev.mine3d.bridge.spi.ToolResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

final class InventoryOps {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-inventory");
    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET
    };
    private static final int EQUIPPED_CANDIDATE_SLOT_OFFSET = 100;

    private static BlockPos lastToolTarget;
    private static int lastToolSlot = -1;
    private static String lastToolItem = "";
    private static boolean lastToolSwapped;

    private InventoryOps() {
    }

    static int invSlotToContainerSlot(int invSlot) {
        int hotbarSize = Inventory.getSelectionSize();
        if (invSlot >= 0 && invSlot < hotbarSize) {
            return InventoryMenu.USE_ROW_SLOT_START + invSlot;
        }
        if (invSlot >= hotbarSize && invSlot < InventoryMenu.INV_SLOT_END) {
            return invSlot;
        }
        throw new IllegalArgumentException("Inventory slot outside main/hotbar range: " + invSlot);
    }

    static int chooseSpareHotbarSlot(Inventory inv, int protectedSlot) {
        int hotbarSize = Inventory.getSelectionSize();
        for (int i = 0; i < hotbarSize; i++) {
            if (i != protectedSlot && inv.getItem(i).isEmpty()) {
                return i;
            }
        }
        for (int i = hotbarSize - 1; i >= 0; i--) {
            if (i == protectedSlot) {
                continue;
            }
            ItemStack stack = inv.getItem(i);
            if (!stack.has(DataComponents.FOOD)
                && stack.getItem() != Items.WATER_BUCKET
                && stack.getItem() != Items.SHIELD) {
                return i;
            }
        }
        for (int i = hotbarSize - 1; i >= 0; i--) {
            if (i != protectedSlot) {
                return i;
            }
        }
        return hotbarSize - 1;
    }

    static String normalizeItemId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("itemId must not be blank");
        }
        String trimmed = raw.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                throw new IllegalArgumentException("Invalid item id: '" + raw + "'");
            }
        }
        int colon = trimmed.indexOf(':');
        if (colon == -1) {
            return "minecraft:" + trimmed;
        }
        if (colon == 0 || colon == trimmed.length() - 1 || trimmed.indexOf(':', colon + 1) != -1) {
            throw new IllegalArgumentException("Invalid namespaced item id: '" + raw + "'");
        }
        return trimmed;
    }

    static String itemIdOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    static int remainingDurability(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
            return 0;
        }
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    static int selectBestToolAndSwap(
        Minecraft mc,
        LocalPlayer player,
        ClientLevel level,
        BlockPos targetPos,
        int protectedHotbarSlot
    ) {
        if (mc == null || player == null || level == null || targetPos == null || mc.gameMode == null) {
            return -1;
        }
        if (level.isOutsideBuildHeight(targetPos.getY()) || !level.hasChunk(targetPos.getX() >> 4, targetPos.getZ() >> 4)) {
            return -1;
        }
        BlockState state = level.getBlockState(targetPos);
        if (state.isAir()) {
            return -1;
        }
        float hardness = state.getDestroySpeed(level, targetPos);
        if (!Float.isFinite(hardness) || hardness < 0.0f) {
            return -1;
        }
        boolean requiresCorrectTool = state.requiresCorrectToolForDrops();
        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);

        List<ToolCandidate> candidates = new ArrayList<>(limit);
        for (int slot = 0; slot < limit; slot++) {
            ItemStack stack = inv.getItem(slot);
            if (stack.isEmpty()) {
                candidates.add(new ToolCandidate(slot, "", 1.0f, false, false, 0));
                continue;
            }
            float rawSpeed = stack.getDestroySpeed(state);
            float destroySpeed = (Float.isFinite(rawSpeed) && rawSpeed >= 0.0f) ? rawSpeed : 0.0f;
            boolean correct = stack.isCorrectToolForDrops(state);
            boolean damageable = stack.isDamageableItem();
            int remaining = remainingDurability(stack);
            candidates.add(new ToolCandidate(slot, itemIdOf(stack), destroySpeed, correct, damageable, remaining));
        }

        int bestSlot = BestToolSelector.selectBestSlot(candidates, hardness, hotbarSize, requiresCorrectTool);
        if (bestSlot < 0) {
            return -1;
        }

        int selectedHotbarSlot;
        boolean swapped = false;
        int previousSlot = inv.getSelectedSlot();
        if (bestSlot < hotbarSize) {
            selectedHotbarSlot = bestSlot;
            if (previousSlot != bestSlot) {
                inv.setSelectedSlot(bestSlot);
            }
        } else {
            if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
                return -1;
            }
            int targetHotbar = chooseSpareHotbarSlot(inv, protectedHotbarSlot);
            mc.gameMode.handleContainerInput(
                player.inventoryMenu.containerId,
                invSlotToContainerSlot(bestSlot),
                targetHotbar,
                ContainerInput.SWAP,
                player
            );
            inv.setSelectedSlot(targetHotbar);
            selectedHotbarSlot = targetHotbar;
            swapped = true;
        }

        String selectedItem = itemIdOf(inv.getItem(selectedHotbarSlot));
        if (swapped
            || previousSlot != selectedHotbarSlot
            || !targetPos.equals(lastToolTarget)
            || selectedHotbarSlot != lastToolSlot
            || !selectedItem.equals(lastToolItem)
            || swapped != lastToolSwapped) {
            lastToolTarget = targetPos.immutable();
            lastToolSlot = selectedHotbarSlot;
            lastToolItem = selectedItem;
            lastToolSwapped = swapped;
            LOGGER.info(
                "TOOL_SELECT target={},{},{} hardness={} reqTool={} slot={} item={} swapped={}",
                targetPos.getX(),
                targetPos.getY(),
                targetPos.getZ(),
                String.format(Locale.ROOT, "%.2f", hardness),
                requiresCorrectTool,
                selectedHotbarSlot,
                selectedItem.isEmpty() ? "minecraft:air" : selectedItem,
                swapped
            );
        }
        return selectedHotbarSlot;
    }

    static int countExpendableBridgeBlocks(LocalPlayer player, Set<String> whitelist) {
        if (player == null || whitelist == null || whitelist.isEmpty()) {
            return 0;
        }
        Inventory inv = player.getInventory();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        int total = 0;
        for (int i = 0; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (matchesWhitelist(stack, whitelist)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    static int ensureBridgeBlockInHotbar(Minecraft mc, LocalPlayer player, Set<String> whitelist) {
        if (mc == null || player == null || whitelist == null || whitelist.isEmpty()) {
            return -1;
        }
        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        int currentSlot = inv.getSelectedSlot();
        if (currentSlot >= 0 && currentSlot < hotbarSize && matchesWhitelist(inv.getItem(currentSlot), whitelist)) {
            return currentSlot;
        }
        for (int i = 0; i < hotbarSize; i++) {
            if (matchesWhitelist(inv.getItem(i), whitelist)) {
                inv.setSelectedSlot(i);
                return i;
            }
        }
        if (mc.gameMode == null || player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return -1;
        }
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        for (int i = hotbarSize; i < limit; i++) {
            if (matchesWhitelist(inv.getItem(i), whitelist)) {
                int targetHotbar = chooseSpareHotbarSlot(inv, -1);
                mc.gameMode.handleContainerInput(
                    player.inventoryMenu.containerId,
                    invSlotToContainerSlot(i),
                    targetHotbar,
                    ContainerInput.SWAP,
                    player
                );
                inv.setSelectedSlot(targetHotbar);
                return targetHotbar;
            }
        }
        return -1;
    }

    private static boolean matchesWhitelist(ItemStack stack, Set<String> whitelist) {
        return stack != null && !stack.isEmpty() && whitelist.contains(itemIdOf(stack));
    }

    static Integer ensureFoodInHotbar(Minecraft mc, LocalPlayer player, int protectedHotbarSlot) {
        if (mc == null || player == null) {
            return null;
        }
        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        for (int i = 0; i < hotbarSize; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.has(DataComponents.FOOD)) {
                return i;
            }
        }
        if (mc.gameMode == null || player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return null;
        }
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        for (int i = hotbarSize; i < limit; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.has(DataComponents.FOOD)) {
                int targetHotbar = chooseSpareHotbarSlot(inv, protectedHotbarSlot);
                mc.gameMode.handleContainerInput(
                    player.inventoryMenu.containerId,
                    invSlotToContainerSlot(i),
                    targetHotbar,
                    ContainerInput.SWAP,
                    player
                );
                return targetHotbar;
            }
        }
        return null;
    }

    static ToolResult equipItem(Minecraft mc, LocalPlayer player, String rawItemId, String hand) {
        if (mc == null || player == null || mc.gameMode == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return ToolResult.failure("Close open container and clear carried item before equipping", "CONTAINER_OPEN");
        }
        String itemId;
        try {
            itemId = normalizeItemId(rawItemId);
        } catch (IllegalArgumentException e) {
            return ToolResult.failure(e.getMessage(), "INVALID_ITEM_ID");
        }
        String normalizedHand = hand == null ? "main" : hand.trim().toLowerCase(Locale.ROOT);
        if (!normalizedHand.equals("main") && !normalizedHand.equals("offhand")) {
            return ToolResult.failure("hand must be 'main' or 'offhand'", "INVALID_HAND");
        }

        Inventory inv = player.getInventory();
        int hotbarSize = Inventory.getSelectionSize();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        int menuId = player.inventoryMenu.containerId;

        if (normalizedHand.equals("main")) {
            int currentSlot = inv.getSelectedSlot();
            if (itemId.equals(itemIdOf(inv.getItem(currentSlot)))) {
                return equipSuccess("main", itemId, currentSlot, player);
            }
            for (int i = 0; i < hotbarSize; i++) {
                if (itemId.equals(itemIdOf(inv.getItem(i)))) {
                    inv.setSelectedSlot(i);
                    return equipSuccess("main", itemId, i, player);
                }
            }
            for (int i = hotbarSize; i < limit; i++) {
                if (itemId.equals(itemIdOf(inv.getItem(i)))) {
                    int targetHotbar = chooseSpareHotbarSlot(inv, -1);
                    mc.gameMode.handleContainerInput(
                        menuId,
                        invSlotToContainerSlot(i),
                        targetHotbar,
                        ContainerInput.SWAP,
                        player
                    );
                    inv.setSelectedSlot(targetHotbar);
                    return equipSuccess("main", itemId, targetHotbar, player);
                }
            }
            if (itemId.equals(itemIdOf(player.getOffhandItem()))) {
                int targetHotbar = inv.getSelectedSlot();
                mc.gameMode.handleContainerInput(
                    menuId,
                    InventoryMenu.SHIELD_SLOT,
                    targetHotbar,
                    ContainerInput.SWAP,
                    player
                );
                return equipSuccess("main", itemId, targetHotbar, player);
            }
            return ToolResult.failure("Item not found in inventory: " + itemId, "ITEM_NOT_FOUND");
        }

        if (itemId.equals(itemIdOf(player.getOffhandItem()))) {
            return equipSuccess("offhand", itemId, InventoryMenu.SHIELD_SLOT, player);
        }
        for (int i = 0; i < hotbarSize; i++) {
            if (itemId.equals(itemIdOf(inv.getItem(i)))) {
                mc.gameMode.handleContainerInput(
                    menuId,
                    InventoryMenu.SHIELD_SLOT,
                    i,
                    ContainerInput.SWAP,
                    player
                );
                return equipSuccess("offhand", itemId, InventoryMenu.SHIELD_SLOT, player);
            }
        }
        for (int i = hotbarSize; i < limit; i++) {
            if (itemId.equals(itemIdOf(inv.getItem(i)))) {
                swapViaThreeClick(mc, player, invSlotToContainerSlot(i), InventoryMenu.SHIELD_SLOT);
                return equipSuccess("offhand", itemId, InventoryMenu.SHIELD_SLOT, player);
            }
        }
        return ToolResult.failure("Item not found in inventory: " + itemId, "ITEM_NOT_FOUND");
    }

    static ToolResult equipArmor(Minecraft mc, LocalPlayer player, boolean autoBest, String rawItemId) {
        if (mc == null || player == null || mc.gameMode == null) {
            return ToolResult.failure("World is not ready", "WORLD_NOT_READY");
        }
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            return ToolResult.failure("Close open container and clear carried item before equipping armor", "CONTAINER_OPEN");
        }

        String filterItemId = null;
        if (rawItemId != null && !rawItemId.isBlank()) {
            try {
                filterItemId = normalizeItemId(rawItemId);
            } catch (IllegalArgumentException e) {
                return ToolResult.failure(e.getMessage(), "INVALID_ITEM_ID");
            }
        } else if (!autoBest) {
            return ToolResult.failure("item_id is required when auto_best is false", "INVALID_ITEM_ID");
        }

        Inventory inv = player.getInventory();
        int limit = Math.min(inv.getContainerSize(), InventoryMenu.INV_SLOT_END);
        List<ArmorCandidate> allCandidates = new ArrayList<>();
        boolean matchedFilterInInventory = false;
        boolean matchedFilterEquippable = false;

        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot slot = ARMOR_SLOTS[i];
            ItemStack worn = player.getItemBySlot(slot);
            ArmorCandidate candidate = toArmorCandidate(EQUIPPED_CANDIDATE_SLOT_OFFSET + i, worn, true);
            if (candidate != null) {
                allCandidates.add(candidate);
            }
        }

        for (int invSlot = 0; invSlot < limit; invSlot++) {
            ItemStack stack = inv.getItem(invSlot);
            if (stack.isEmpty()) {
                continue;
            }
            String id = itemIdOf(stack);
            if (filterItemId != null && !filterItemId.equals(id)) {
                continue;
            }
            if (filterItemId != null) {
                matchedFilterInInventory = true;
            }
            ArmorCandidate candidate = toArmorCandidate(invSlot, stack, false);
            if (candidate != null) {
                allCandidates.add(candidate);
                if (filterItemId != null) {
                    matchedFilterEquippable = true;
                }
            }
        }

        if (filterItemId != null) {
            if (!matchedFilterInInventory) {
                for (EquipmentSlot slot : ARMOR_SLOTS) {
                    if (filterItemId.equals(itemIdOf(player.getItemBySlot(slot)))) {
                        JsonObject payload = new JsonObject();
                        payload.add("equipped", new JsonArray());
                        payload.addProperty("alreadyWorn", true);
                        payload.add("worn", wornArmorJson(player));
                        return ToolResult.success("Armor already equipped: " + filterItemId, payload.toString());
                    }
                }
                return ToolResult.failure("Item not found in inventory: " + filterItemId, "ITEM_NOT_FOUND");
            }
            if (!matchedFilterEquippable) {
                return ToolResult.failure("Item is not equippable armor: " + filterItemId, "NOT_EQUIPPABLE");
            }
        }

        JsonArray equippedArray = new JsonArray();
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            EquipmentSlot eqSlot = ARMOR_SLOTS[i];
            String slotName = armorSlotName(eqSlot);
            List<ArmorCandidate> slotCandidates;
            if (filterItemId != null) {
                String targetId = filterItemId;
                slotCandidates = new ArrayList<>();
                for (ArmorCandidate candidate : allCandidates) {
                    if (!candidate.armorSlot().equals(slotName)) {
                        continue;
                    }
                    if (!autoBest && candidate.currentlyEquipped()) {
                        continue;
                    }
                    if (candidate.currentlyEquipped() || targetId.equals(candidate.itemId())) {
                        slotCandidates.add(candidate);
                    }
                }
            } else {
                slotCandidates = allCandidates;
            }

            Optional<ArmorCandidate> bestOpt = BestArmorSelector.selectBest(slotCandidates, slotName);
            if (bestOpt.isEmpty() || bestOpt.get().currentlyEquipped()) {
                continue;
            }
            ArmorCandidate best = bestOpt.get();
            int armorMenuSlot = InventoryMenu.ARMOR_SLOT_START + i;
            Slot targetMenuSlot = player.inventoryMenu.getSlot(armorMenuSlot);
            ItemStack invStack = inv.getItem(best.slot());
            if (!targetMenuSlot.mayPlace(invStack)) {
                if (filterItemId != null) {
                    return ToolResult.failure("Item cannot be placed in " + slotName + " slot: " + filterItemId, "NOT_EQUIPPABLE");
                }
                continue;
            }
            if (!targetMenuSlot.getItem().isEmpty() && !targetMenuSlot.mayPickup(player)) {
                if (filterItemId != null) {
                    return ToolResult.failure("Currently worn " + slotName + " armor cannot be removed", "CANNOT_UNEQUIP");
                }
                continue;
            }

            String previousId = itemIdOf(player.getItemBySlot(eqSlot));
            int invMenuSlot = invSlotToContainerSlot(best.slot());
            swapViaThreeClick(mc, player, invMenuSlot, armorMenuSlot);

            JsonObject change = new JsonObject();
            change.addProperty("slot", slotName);
            change.addProperty("itemId", best.itemId());
            change.addProperty("previousItemId", previousId.isEmpty() ? null : previousId);
            equippedArray.add(change);
        }

        JsonObject payload = new JsonObject();
        payload.add("equipped", equippedArray);
        payload.add("worn", wornArmorJson(player));
        String message = equippedArray.isEmpty()
            ? "Armor already optimal"
            : "Equipped " + equippedArray.size() + " armor piece(s)";
        return ToolResult.success(message, payload.toString());
    }

    private static void swapViaThreeClick(Minecraft mc, LocalPlayer player, int sourceMenuSlot, int targetMenuSlot) {
        AbstractContainerMenu menu = player.containerMenu;
        int containerId = menu.containerId;
        mc.gameMode.handleContainerInput(containerId, sourceMenuSlot, 0, ContainerInput.PICKUP, player);
        mc.gameMode.handleContainerInput(containerId, targetMenuSlot, 0, ContainerInput.PICKUP, player);
        if (!menu.getCarried().isEmpty()) {
            mc.gameMode.handleContainerInput(containerId, sourceMenuSlot, 0, ContainerInput.PICKUP, player);
        }
        if (!menu.getCarried().isEmpty()) {
            for (int i = InventoryMenu.INV_SLOT_START; i < InventoryMenu.USE_ROW_SLOT_END; i++) {
                if (menu.getSlot(i).getItem().isEmpty()) {
                    mc.gameMode.handleContainerInput(containerId, i, 0, ContainerInput.PICKUP, player);
                    if (menu.getCarried().isEmpty()) {
                        break;
                    }
                }
            }
        }
    }

    private static ArmorCandidate toArmorCandidate(int candidateSlot, ItemStack stack, boolean currentlyEquipped) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable == null || !equippable.slot().isArmor()) {
            return null;
        }
        EquipmentSlot eqSlot = equippable.slot();
        String slotName = armorSlotName(eqSlot);
        if (slotName == null) {
            return null;
        }
        ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double armor = sanitizeNonNegative(modifiers.compute(Attributes.ARMOR, 0.0, eqSlot));
        double toughness = sanitizeNonNegative(modifiers.compute(Attributes.ARMOR_TOUGHNESS, 0.0, eqSlot));
        double knockbackRes = sanitizeNonNegative(modifiers.compute(Attributes.KNOCKBACK_RESISTANCE, 0.0, eqSlot));
        return new ArmorCandidate(
            candidateSlot,
            slotName,
            itemIdOf(stack),
            armor,
            toughness,
            knockbackRes,
            remainingDurability(stack),
            stack.isDamageableItem(),
            currentlyEquipped
        );
    }

    private static double sanitizeNonNegative(double value) {
        return Double.isFinite(value) && value >= 0.0 ? value : 0.0;
    }

    private static String armorSlotName(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> "head";
            case CHEST -> "chest";
            case LEGS -> "legs";
            case FEET -> "feet";
            default -> null;
        };
    }

    private static ToolResult equipSuccess(String hand, String itemId, int slot, LocalPlayer player) {
        JsonObject payload = new JsonObject();
        payload.addProperty("equipped", true);
        payload.addProperty("hand", hand);
        payload.addProperty("itemId", itemId);
        payload.addProperty("slot", slot);
        String mainId = itemIdOf(player.getMainHandItem());
        String offId = itemIdOf(player.getOffhandItem());
        payload.addProperty("mainHand", mainId.isEmpty() ? null : mainId);
        payload.addProperty("offhand", offId.isEmpty() ? null : offId);
        return ToolResult.success("Equipped " + itemId + " in " + hand, payload.toString());
    }

    private static JsonObject wornArmorJson(LocalPlayer player) {
        JsonObject worn = new JsonObject();
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            String id = itemIdOf(player.getItemBySlot(slot));
            worn.addProperty(armorSlotName(slot), id.isEmpty() ? null : id);
        }
        return worn;
    }
}
