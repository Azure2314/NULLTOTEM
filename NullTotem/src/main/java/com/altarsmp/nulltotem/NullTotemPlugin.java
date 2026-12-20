package com.altarsmp.nulltotem;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.*;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class NullTotemPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private NamespacedKey totemKey, ownerKey, temporaryKey, nullKey;

    private final Map<UUID, Squad> squads = new ConcurrentHashMap<>();
    private final Map<UUID, Long> mainCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> armyCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cannonCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> trusted = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSummonAttempt = new ConcurrentHashMap<>();

    private BukkitTaskPlaceholder unused; // REMOVE THIS LINE
}
