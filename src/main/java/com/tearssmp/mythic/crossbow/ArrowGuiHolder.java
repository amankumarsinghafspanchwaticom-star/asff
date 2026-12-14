package com.tearssmp.mythic.crossbow;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

public final class ArrowGuiHolder implements InventoryHolder {

    private final String crossbowUid;
    private final int page;
    private final String searchQuery;
    private Inventory inventory;

    public ArrowGuiHolder(String crossbowUid, int page, String searchQuery) {
        this.crossbowUid = crossbowUid;
        this.page = page;
        this.searchQuery = searchQuery != null ? searchQuery : "";
    }

    public String getCrossbowUid() { return crossbowUid; }
    public int getPage() { return page; }
    public String getSearchQuery() { return searchQuery; }
    public void setInventory(Inventory inventory) { this.inventory = inventory; }

    @Override
    public @NotNull Inventory getInventory() { return inventory; }
}
