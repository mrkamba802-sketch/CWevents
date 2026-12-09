package me.clacyworld.cwairdrop.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

public final class LootMenuHolder implements InventoryHolder {

    private final int page;
    private final String eventId;
    private Inventory inventory;

    public LootMenuHolder(int page, String eventId) {
        this.page = page;
        this.eventId = eventId;
    }

    public int getPage() {
        return page;
    }

    public String getEventId() {
        return eventId;
    }

    public void setInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
