package com.mcpapi.tooling.api.event;

import com.mcpapi.tooling.api.capability.CapabilityCatalog;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired when the capability catalog is rebuilt or updated.
 * Other plugins can listen to this event to react to catalog changes.
 */
public class CapabilitiesChangedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final CapabilityCatalog catalog;
    private final int addedCount;
    private final int removedCount;
    private final String reason;

    public CapabilitiesChangedEvent(CapabilityCatalog catalog, int addedCount, int removedCount, String reason) {
        super(true); // async
        this.catalog = catalog;
        this.addedCount = addedCount;
        this.removedCount = removedCount;
        this.reason = reason;
    }

    public CapabilityCatalog getCatalog() { return catalog; }
    public int getAddedCount() { return addedCount; }
    public int getRemovedCount() { return removedCount; }
    public String getReason() { return reason; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
