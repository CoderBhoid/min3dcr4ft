package dev.mine3d.builder;

import dev.mine3d.spatial.InteractableRecord;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public record MaterialManifest(Map<String, Integer> counts) {
    public record DeficitReport(
        Map<String, Integer> availableInInventory,
        Map<String, Integer> availableInContainers,
        Map<String, Integer> missing
    ) {
        public DeficitReport {
            Objects.requireNonNull(availableInInventory, "availableInInventory");
            Objects.requireNonNull(availableInContainers, "availableInContainers");
            Objects.requireNonNull(missing, "missing");
            availableInInventory = Collections.unmodifiableMap(new TreeMap<>(availableInInventory));
            availableInContainers = Collections.unmodifiableMap(new TreeMap<>(availableInContainers));
            missing = Collections.unmodifiableMap(new TreeMap<>(missing));
        }
    }

    public MaterialManifest {
        Objects.requireNonNull(counts, "counts");
        TreeMap<String, Integer> sorted = new TreeMap<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String itemId = Objects.requireNonNull(entry.getKey(), "itemId");
            int qty = Objects.requireNonNull(entry.getValue(), "quantity");
            if (qty < 0) {
                throw new IllegalArgumentException("Negative quantity for " + itemId + ": " + qty);
            }
            if (qty > 0) {
                sorted.put(itemId, qty);
            }
        }
        counts = Collections.unmodifiableMap(sorted);
    }

    public static MaterialManifest fromBlueprint(Blueprint blueprint) {
        Objects.requireNonNull(blueprint, "blueprint");
        TreeMap<String, Integer> totals = new TreeMap<>();
        for (BlockStateSpec state : blueprint.blocks().values()) {
            if (state.isAir() || state.isFluid() || state.isSecondaryHalf()) {
                continue;
            }
            totals.merge(state.baseItemId(), 1, Integer::sum);
        }
        return new MaterialManifest(totals);
    }

    public DeficitReport computeDeficits(
        Map<String, Integer> inventory,
        Collection<InteractableRecord> knownContainers
    ) {
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(knownContainers, "knownContainers");
        TreeMap<String, Integer> containerTotals = new TreeMap<>();
        for (InteractableRecord record : knownContainers) {
            if (record == null) {
                continue;
            }
            for (Map.Entry<String, Integer> entry : record.containerSummary().entrySet()) {
                int qty = entry.getValue() == null ? 0 : Math.max(0, entry.getValue());
                if (qty > 0) {
                    containerTotals.merge(entry.getKey(), qty, Integer::sum);
                }
            }
        }

        TreeMap<String, Integer> availInv = new TreeMap<>();
        TreeMap<String, Integer> availCont = new TreeMap<>();
        TreeMap<String, Integer> missing = new TreeMap<>();

        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String itemId = entry.getKey();
            int needed = entry.getValue();
            int inInv = Math.max(0, inventory.getOrDefault(itemId, 0));
            int inCont = Math.max(0, containerTotals.getOrDefault(itemId, 0));
            if (inInv > 0) {
                availInv.put(itemId, inInv);
            }
            if (inCont > 0) {
                availCont.put(itemId, inCont);
            }
            int deficit = needed - inInv - inCont;
            if (deficit > 0) {
                missing.put(itemId, deficit);
            }
        }
        return new DeficitReport(availInv, availCont, missing);
    }

    public int countOf(String itemId) {
        return counts.getOrDefault(itemId, 0);
    }

    public int totalBlocks() {
        int sum = 0;
        for (int qty : counts.values()) {
            sum += qty;
        }
        return sum;
    }
}
