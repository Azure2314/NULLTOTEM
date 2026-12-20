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
import org.bukkit.scheduler.BukkitTask;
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

    private BukkitTask followTask;

    private static final class Squad {
        final UUID owner;
        final Set<UUID> main = ConcurrentHashMap.newKeySet();
        final Set<UUID> temporary = ConcurrentHashMap.newKeySet();

        Squad(UUID owner) {
            this.owner = owner;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();

        totemKey = new NamespacedKey(this, "null_totem");
        ownerKey = new NamespacedKey(this, "null_owner");
        temporaryKey = new NamespacedKey(this, "null_temporary");
        nullKey = new NamespacedKey(this, "null_warrior");

        Objects.requireNonNull(getCommand("nulltotem")).setExecutor(this);
        Objects.requireNonNull(getCommand("nulltrusted")).setExecutor(this);

        getServer().getPluginManager().registerEvents(this, this);

        followTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::tickSquads,
                20L,
                Math.max(10L, getConfig().getLong("follow-check-interval-ticks", 20))
        );

        getLogger().info("NullTotem enabled.");
    }

    @Override
    public void onDisable() {
        if (followTask != null) {
            followTask.cancel();
        }

        for (BossBar bar : bars.values()) {
            bar.removeAll();
        }

        for (Squad squad : squads.values()) {
            for (UUID id : allIds(squad)) {
                Entity entity = Bukkit.getEntity(id);

                if (entity != null && entity.isValid()) {
                    entity.remove();
                }
            }
        }

        squads.clear();
        bars.clear();
    }

    private Set<UUID> allIds(Squad squad) {
        Set<UUID> ids = new HashSet<>(squad.main);
        ids.addAll(squad.temporary);
        return ids;
    }

    private ItemStack createTotem() {
        ItemStack item = new ItemStack(Material.TOTEM_OF_UNDYING);
        ItemMeta meta = item.getItemMeta();

        meta.setDisplayName(
                ChatColor.DARK_PURPLE + "" + ChatColor.BOLD + "Totem of Null"
        );

        meta.setLore(List.of(
                ChatColor.GRAY + "A relic that calls the Null warriors.",
                ChatColor.YELLOW + "Offhand to summon your guardians",
                ChatColor.DARK_GRAY + "Shift + Right Click: Wither Cannon",
                ChatColor.DARK_GRAY + "Shift + Left Click: Null Army"
        ));

        meta.addEnchant(Enchantment.UNBREAKING, 1, true);

        meta.getPersistentDataContainer().set(
                totemKey,
                PersistentDataType.BYTE,
                (byte) 1
        );

        item.setItemMeta(meta);
        return item;
    }

    private boolean isTotem(ItemStack item) {
        return item != null
                && item.getType() == Material.TOTEM_OF_UNDYING
                && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer()
                .has(totemKey, PersistentDataType.BYTE);
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {

        if (command.getName().equalsIgnoreCase("nulltotem")) {

            if (!sender.isOp() && !sender.hasPermission("nulltotem.admin")) {
                sender.sendMessage(ChatColor.RED + "You don't have permission.");
                return true;
            }

            if (args.length < 1
                    || !args[0].equalsIgnoreCase("give")
                    || args.length > 2) {

                sender.sendMessage(
                        ChatColor.YELLOW + "Usage: /nulltotem give [player]"
                );
                return true;
            }

            Player target = args.length == 2
                    ? Bukkit.getPlayerExact(args[1])
                    : (sender instanceof Player p ? p : null);

            if (target == null) {
                sender.sendMessage(
                        ChatColor.RED + "Player not found. From console, specify a player."
                );
                return true;
            }

            target.getInventory().addItem(createTotem());

            sender.sendMessage(
                    ChatColor.GREEN + "Gave a Totem of Null to " + target.getName() + "."
            );

            return true;
        }

        if (command.getName().equalsIgnoreCase("nulltrusted")) {

            if (!(sender instanceof Player player)) {
                sender.sendMessage("Players only.");
                return true;
            }

            if (args.length != 1) {
                player.sendMessage(
                        ChatColor.YELLOW + "Usage: /nulltrusted <player>"
                );
                return true;
            }

            OfflinePlayer target = Bukkit.getOfflinePlayer(args[0]);

            if (target.getUniqueId().equals(player.getUniqueId())) {
                player.sendMessage(ChatColor.RED + "You cannot trust yourself.");
                return true;
            }

            Set<UUID> set = trusted.computeIfAbsent(
                    player.getUniqueId(),
                    k -> ConcurrentHashMap.newKeySet()
            );

            if (set.remove(target.getUniqueId())) {
                player.sendMessage(
                        ChatColor.YELLOW + target.getName() + " is no longer trusted."
                );
            } else {
                player.sendMessage(
                        ChatColor.GREEN + target.getName() + " is now trusted."
                );
            }

            saveTrusted();
            return true;
        }

        return false;
    }

    private void saveTrusted() {
        for (UUID owner : new HashSet<>(trusted.keySet())) {
            List<String> values = trusted.get(owner)
                    .stream()
                    .map(UUID::toString)
                    .toList();

            getConfig().set("trusted." + owner, values);
        }

        saveConfig();
    }

    private boolean isTrusted(UUID owner, UUID target) {
        return trusted.getOrDefault(
                owner,
                Collections.emptySet()
        ).contains(target);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        String path = "trusted." + event.getPlayer().getUniqueId();

        if (getConfig().isList(path)) {
            Set<UUID> set = ConcurrentHashMap.newKeySet();

            for (String value : getConfig().getStringList(path)) {
                try {
                    set.add(UUID.fromString(value));
                } catch (IllegalArgumentException ignored) {
                }
            }

            trusted.put(event.getPlayer().getUniqueId(), set);
        }
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();

        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()
                    && isTotem(player.getInventory().getItemInOffHand())) {
                trySummon(player);
            }
        });
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()
                    && isTotem(player.getInventory().getItemInOffHand())) {
                trySummon(player);
            }
        });
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()
                    && isTotem(player.getInventory().getItemInOffHand())) {
                trySummon(player);
            }
        });
    }

    private void trySummon(Player owner) {
        if (!isTotem(owner.getInventory().getItemInOffHand())) {
            return;
        }

        long now = System.currentTimeMillis();

        if (now - lastSummonAttempt.getOrDefault(
                owner.getUniqueId(), 0L
        ) < 1500) {
            return;
        }

        lastSummonAttempt.put(owner.getUniqueId(), now);

        Squad current = squads.get(owner.getUniqueId());

        if (current != null) {
            prune(current);

            if (!current.main.isEmpty()) {
                return;
            }
        }

        if (remaining(mainCooldowns, owner.getUniqueId()) > 0) {
            return;
        }

        Squad squad = new Squad(owner.getUniqueId());
        squads.put(owner.getUniqueId(), squad);

        owner.getWorld().getPlayers().forEach(player ->
                player.sendMessage(
                        ChatColor.GRAY + "dsnjfinu23fa joined the game"
                )
        );

        for (int i = 0; i < 5; i++) {
            Location landing = owner.getLocation().clone().add(
                    (i - 2) * 2.0,
                    0,
                    (i % 2 == 0 ? 2 : -2)
            );

            spawnPearlVisual(owner, landing, () -> {
                if (!owner.isOnline() || !owner.isValid()) {
                    return;
                }

                spawnNull(owner, landing, false, squad);
            });
        }
    }

    private void spawnPearlVisual(
            Player owner,
            Location landing,
            Runnable after
    ) {

        Location start = landing.clone().add(
                0,
                getConfig().getDouble("summon-height", 18),
                0
        );

        ItemDisplay pearl = owner.getWorld().spawn(
                start,
                ItemDisplay.class,
                display -> {
                    display.setItemStack(new ItemStack(Material.ENDER_PEARL));
                    display.setBillboard(Display.Billboard.CENTER);
                }
        );

        Vector velocity = new Vector(0, -0.8, 0);

        new org.bukkit.scheduler.BukkitRunnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!pearl.isValid()
                        || ticks++ >= 60
                        || pearl.getLocation().getY() <= landing.getY() + 1) {

                    pearl.remove();
                    cancel();
                    after.run();
                    return;
                }

                pearl.teleport(pearl.getLocation().add(velocity));

                pearl.getWorld().spawnParticle(
                        Particle.PORTAL,
                        pearl.getLocation(),
                        3,
                        .2,
                        .2,
                        .2,
                        .02
                );
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private void spawnNull(
            Player owner,
            Location at,
            boolean temporary,
            Squad squad
    ) {

        Location spawn = at.clone();

        spawn.setY(Math.max(
                spawn.getY(),
                owner.getWorld().getHighestBlockYAt(spawn) + 1
        ));

        Zombie zombie = owner.getWorld().spawn(
                spawn,
                Zombie.class,
                mob -> {

                    mob.setCustomName(
                            ChatColor.DARK_PURPLE + "NULL "
                                    + ChatColor.GRAY + "dsnjfinu23fa"
                    );

                    mob.setCustomNameVisible(true);
                    mob.setAdult();
                    mob.setCanPickupItems(false);
                    mob.setRemoveWhenFarAway(false);
                    mob.setPersistent(true);

                    mob.getPersistentDataContainer().set(
                            nullKey,
                            PersistentDataType.BYTE,
                            (byte) 1
                    );

                    mob.getPersistentDataContainer().set(
                            ownerKey,
                            PersistentDataType.STRING,
                            owner.getUniqueId().toString()
                    );

                    mob.getPersistentDataContainer().set(
                            temporaryKey,
                            PersistentDataType.BYTE,
                            temporary ? (byte) 1 : (byte) 0
                    );

                    mob.getEquipment().setHelmet(
                            enchantArmor(Material.NETHERITE_HELMET)
                    );

                    mob.getEquipment().setChestplate(
                            enchantArmor(Material.NETHERITE_CHESTPLATE)
                    );

                    mob.getEquipment().setLeggings(
                            enchantArmor(Material.NETHERITE_LEGGINGS)
                    );

                    mob.getEquipment().setBoots(
                            enchantArmor(Material.NETHERITE_BOOTS)
                    );

                    ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
                    sword.addEnchantment(Enchantment.SHARPNESS, 2);

                    mob.getEquipment().setItemInMainHand(sword);
                    mob.getEquipment().setItemInMainHandDropChance(0);

                    mob.getEquipment().setHelmetDropChance(0);
                    mob.getEquipment().setChestplateDropChance(0);
                    mob.getEquipment().setLeggingsDropChance(0);
                    mob.getEquipment().setBootsDropChance(0);

                    mob.addPotionEffect(new PotionEffect(
                            PotionEffectType.SPEED,
                            Integer.MAX_VALUE,
                            0,
                            true,
                            false
                    ));

                    mob.addPotionEffect(new PotionEffect(
                            PotionEffectType.FIRE_RESISTANCE,
                            Integer.MAX_VALUE,
                            0,
                            true,
                            false
                    ));

                    mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40.0);
                    mob.setHealth(40.0);
                }
        );

        if (temporary) {
            squad.temporary.add(zombie.getUniqueId());
        } else {
            squad.main.add(zombie.getUniqueId());
        }
    }

    private ItemStack enchantArmor(Material type) {
        ItemStack item = new ItemStack(type);
        item.addEnchantment(Enchantment.PROTECTION, 3);
        return item;
    }

    @EventHandler
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }

        UUID attackerOwner = ownerOf(event.getDamager());

        if (attackerOwner != null
                && isTrusted(attackerOwner, victim.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onOwnerAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player owner)
                || !(event.getEntity() instanceof Player target)) {
            return;
        }

        Squad squad = squads.get(owner.getUniqueId());

        if (squad == null
                || isTrusted(owner.getUniqueId(), target.getUniqueId())) {
            return;
        }

        prune(squad);

        for (UUID id : squad.main) {
            Entity entity = Bukkit.getEntity(id);

            if (entity instanceof Zombie zombie && zombie.isValid()) {
                zombie.setTarget(target);
                zombie.swingMainHand();
            }
        }

        for (UUID id : squad.temporary) {
            Entity entity = Bukkit.getEntity(id);

            if (entity instanceof Zombie zombie && zombie.isValid()) {
                zombie.setTarget(target);
                zombie.swingMainHand();
            }
        }
    }

    private UUID ownerOf(Entity entity) {
        if (entity instanceof Projectile projectile
                && projectile.getShooter() instanceof Entity shooter) {
            entity = shooter;
        }

        String raw = entity.getPersistentDataContainer().get(
                ownerKey,
                PersistentDataType.STRING
        );

        try {
            return raw == null ? null : UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie)
                || !zombie.getPersistentDataContainer().has(
                        nullKey,
                        PersistentDataType.BYTE
                )) {
            return;
        }

        event.getDrops().clear();
        event.setDroppedExp(0);

        UUID owner = ownerOf(zombie);

        if (owner == null) {
            return;
        }

        Squad squad = squads.get(owner);

        boolean temporary = zombie.getPersistentDataContainer().getOrDefault(
                temporaryKey,
                PersistentDataType.BYTE,
                (byte) 0
        ) == 1;

        if (squad != null) {
            (temporary ? squad.temporary : squad.main).remove(
                    zombie.getUniqueId()
            );

            if (!temporary) {
                zombie.getWorld().playSound(
                        zombie.getLocation(),
                        Sound.ENTITY_WITHER_DEATH,
                        .35f,
                        1.0f
                );

                Bukkit.broadcastMessage(
                        ChatColor.DARK_PURPLE + "dsnjfinu23fa was slain."
                );

                prune(squad);

                if (squad.main.isEmpty()) {
                    mainCooldowns.put(
                            owner,
                            System.currentTimeMillis() + 120_000L
                    );

                    showCooldown(
                            owner,
                            mainCooldowns.get(owner),
                            "Null Summoning"
                    );
                }
            }
        }
    }

    @EventHandler
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie)
                || !zombie.getPersistentDataContainer().has(
                        nullKey,
                        PersistentDataType.BYTE
                )) {
            return;
        }

        if (!(event.getTarget() instanceof Player target)) {
            event.setCancelled(true);
            return;
        }

        UUID owner = ownerOf(zombie);

        if (owner == null
                || target.getUniqueId().equals(owner)
                || isTrusted(owner, target.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    private void tickSquads() {
        for (Squad squad : squads.values()) {
            Player owner = Bukkit.getPlayer(squad.owner);

            if (owner == null || !owner.isOnline()) {
                continue;
            }

            prune(squad);

            for (UUID id : allIds(squad)) {
                Entity entity = Bukkit.getEntity(id);

                if (!(entity instanceof Zombie zombie)
                        || !zombie.isValid()) {
                    continue;
                }

                if (zombie.getTarget() instanceof Player target
                        && (target.getUniqueId().equals(owner.getUniqueId())
                        || isTrusted(owner.getUniqueId(), target.getUniqueId()))) {
                    zombie.setTarget(null);
                }

                if (zombie.getTarget() == null) {
                    double distance = zombie.getLocation().distanceSquared(
                            owner.getLocation()
                    );

                    if (distance > Math.pow(
                            getConfig().getDouble("teleport-distance", 24),
                            2
                    )) {

                        Location back = owner.getLocation().clone().add(
                                (Math.random() - .5) * 4,
                                0,
                                (Math.random() - .5) * 4
                        );

                        back.setY(
                                owner.getWorld().getHighestBlockYAt(back) + 1
                        );

                        zombie.teleport(back);

                    } else if (distance > 16) {
                        zombie.getPathfinder().moveTo(
                                owner.getLocation(),
                                1.15
                        );
                    }
                }

                if (zombie.getHealth() <= zombie.getMaxHealth() * .5) {
                    zombie.swingMainHand();

                    zombie.setHealth(Math.min(
                            zombie.getMaxHealth(),
                            zombie.getHealth() + 8
                    ));

                    zombie.getWorld().playSound(
                            zombie.getLocation(),
                            Sound.ENTITY_GENERIC_EAT,
                            .5f,
                            1f
                    );
                }
            }
        }

        updateBars();
    }

    private void prune(Squad squad) {
        squad.main.removeIf(id -> {
            Entity entity = Bukkit.getEntity(id);
            return entity == null || !entity.isValid() || entity.isDead();
        });

        squad.temporary.removeIf(id -> {
            Entity entity = Bukkit.getEntity(id);
            return entity == null || !entity.isValid() || entity.isDead();
        });
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();

        if (!isTotem(player.getInventory().getItemInOffHand())
                || !player.isSneaking()) {
            return;
        }

        if (event.getAction().isRightClick()) {
            event.setCancelled(true);
            fireCannon(player);
        }
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent event) {
        Player player = event.getPlayer();

        if (event.getAnimationType() != PlayerAnimationType.ARM_SWING
                || !player.isSneaking()
                || !isTotem(player.getInventory().getItemInOffHand())) {
            return;
        }

        fireArmy(player);
    }

    private void fireCannon(Player owner) {
        UUID id = owner.getUniqueId();

        if (remaining(cannonCooldowns, id) > 0) {
            owner.sendMessage(
                    ChatColor.RED + "Wither Cannon cooldown: "
                            + format(remaining(cannonCooldowns, id))
            );
            return;
        }

        cannonCooldowns.put(
                id,
                System.currentTimeMillis() + 60_000L
        );

        int count = getConfig().getInt("wither-cannon-projectiles", 12);
        double radius = getConfig().getDouble("wither-cannon-radius", 30);

        for (int i = 0; i < count; i++) {
            double angle = 2 * Math.PI * i / count;

            Location origin = owner.getLocation().clone().add(
                    Math.cos(angle) * radius,
                    18 + (i % 3) * 2,
                    Math.sin(angle) * radius
            );

            Vector direction = owner.getLocation().toVector()
                    .subtract(origin.toVector())
                    .normalize();

            WitherSkull skull = owner.getWorld().spawn(
                    origin,
                    WitherSkull.class,
                    projectile -> {
                        projectile.setDirection(direction);
                        projectile.setShooter(owner);
                        projectile.setYield(0);
                        projectile.setIsIncendiary(false);
                    }
            );

            skull.setVelocity(direction.multiply(.65));
        }

        owner.getWorld().playSound(
                owner.getLocation(),
                Sound.ENTITY_WITHER_SHOOT,
                .6f,
                .8f
        );
    }

    @EventHandler
    public void onSkullExplode(ExplosionPrimeEvent event) {
        if (event.getEntity() instanceof WitherSkull skull
                && skull.getShooter() instanceof Player) {
            event.setCancelled(true);
            skull.remove();
        }
    }

    @EventHandler
    public void onSkullHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof WitherSkull skull)) {
            return;
        }

        if (!(skull.getShooter() instanceof Player owner)) {
            return;
        }

        if (event.getHitEntity() instanceof Player victim) {
            if (victim.getUniqueId().equals(owner.getUniqueId())
                    || isTrusted(owner.getUniqueId(), victim.getUniqueId())) {
                return;
            }

            victim.damage(8.0, owner);

            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.WITHER,
                    100,
                    1
            ));
        }

        skull.remove();
    }

    private void fireArmy(Player owner) {
        UUID id = owner.getUniqueId();

        if (remaining(armyCooldowns, id) > 0) {
            owner.sendMessage(
                    ChatColor.RED + "Null Army cooldown: "
                            + format(remaining(armyCooldowns, id))
            );
            return;
        }

        Squad squad = squads.get(id);

        if (squad == null || squad.main.isEmpty()) {
            owner.sendMessage(
                    ChatColor.RED + "Summon your main Null squad first."
            );
            return;
        }

        armyCooldowns.put(
                id,
                System.currentTimeMillis() + 240_000L
        );

        for (int i = 0; i < 20; i++) {
            double angle = 2 * Math.PI * i / 20;

            Location landing = owner.getLocation().clone().add(
                    Math.cos(angle) * 4,
                    0,
                    Math.sin(angle) * 4
            );

            spawnPearlVisual(owner, landing, () -> {
                if (owner.isOnline()) {
                    spawnNull(owner, landing, true, squad);
                }
            });
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (UUID nullId : new HashSet<>(squad.temporary)) {
                Entity entity = Bukkit.getEntity(nullId);

                if (entity != null) {
                    entity.remove();
                }

                squad.temporary.remove(nullId);
            }
        }, 35L * 20L);

        showCooldown(
                id,
                armyCooldowns.get(id),
                "Null Army"
        );
    }

    private long remaining(Map<UUID, Long> map, UUID id) {
        return Math.max(
                0L,
                map.getOrDefault(id, 0L) - System.currentTimeMillis()
        );
    }

    private String format(long ms) {
        long seconds = (ms + 999) / 1000;

        return String.format(
                "%d:%02d",
                seconds / 60,
                seconds % 60
        );
    }

    private void showCooldown(UUID owner, long until, String title) {
        Player player = Bukkit.getPlayer(owner);

        if (player == null) {
            return;
        }

        BossBar bar = bars.computeIfAbsent(
                owner,
                key -> Bukkit.createBossBar(
                        title,
                        BarColor.PURPLE,
                        BarStyle.SOLID
                )
        );

        bar.setTitle(
                ChatColor.DARK_PURPLE + title + " "
                        + format(until - System.currentTimeMillis())
        );

        bar.addPlayer(player);
        bar.setVisible(true);
    }

    private void updateBars() {
        for (Iterator<Map.Entry<UUID, BossBar>> it =
             bars.entrySet().iterator(); it.hasNext();) {

            Map.Entry<UUID, BossBar> entry = it.next();

            long until = Math.max(
                    mainCooldowns.getOrDefault(entry.getKey(), 0L),
                    Math.max(
                            armyCooldowns.getOrDefault(entry.getKey(), 0L),
                            cannonCooldowns.getOrDefault(entry.getKey(), 0L)
                    )
            );

            long left = until - System.currentTimeMillis();
            BossBar bar = entry.getValue();

            if (left <= 0) {
                bar.removeAll();
                it.remove();
            } else {
                bar.setTitle(
                        ChatColor.DARK_PURPLE + "Totem Cooldown "
                                + format(left)
                );

                bar.setProgress(
                        Math.max(.01, Math.min(1, left / 240000.0))
                );
            }
        }
    }
}
