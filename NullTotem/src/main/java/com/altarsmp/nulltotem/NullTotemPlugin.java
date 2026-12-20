
package com.altarsmp.nulltotem;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.boss.*;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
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

public final class NullTotemPlugin extends JavaPlugin
        implements Listener, CommandExecutor {

    private NamespacedKey totemKey, ownerKey, temporaryKey, nullKey, cannonKey;

    private final Map<UUID, Squad> squads = new ConcurrentHashMap<>();
    private final Map<UUID, Long> mainCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> armyCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cannonCooldowns = new ConcurrentHashMap<>();
    private final Map<UUID, Long> cannonEnds = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> trusted = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastSummonAttempt = new ConcurrentHashMap<>();

    private BukkitTask followTask;

    // WITHER CANNON
    private static final int CANNON_WAVES = 20;
    private static final long CANNON_INTERVAL = 70L;
    private static final int CANNON_SKULLS_PER_WAVE = 48;
    private static final double CANNON_RADIUS = 30.0;
    private static final long CANNON_DURATION_MS = 70_000L;

    // NULL FOLLOWING
    private static final double FOLLOW_DISTANCE = 3.0;
    private static final double TELEPORT_DISTANCE = 16.0;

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
        cannonKey = new NamespacedKey(this, "null_cannon");

        Objects.requireNonNull(getCommand("nulltotem")).setExecutor(this);
        Objects.requireNonNull(getCommand("nulltrusted")).setExecutor(this);

        getServer().getPluginManager().registerEvents(this, this);

        followTask = Bukkit.getScheduler().runTaskTimer(
                this,
                this::tickSquads,
                20L,
                Math.max(10L, getConfig().getLong(
                        "follow-check-interval-ticks", 20))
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

        for (Squad squad : new ArrayList<>(squads.values())) {
            removeSquadEntities(squad);
        }

        squads.clear();
        bars.clear();
    }

    private Set<UUID> allIds(Squad squad) {
        Set<UUID> ids = new HashSet<>(squad.main);
        ids.addAll(squad.temporary);
        return ids;
    }

    private void removeSquadEntities(Squad squad) {
        for (UUID id : allIds(squad)) {
            Entity entity = Bukkit.getEntity(id);

            if (entity != null && entity.isValid()) {
                entity.remove();
            }
        }
    }

    private void cleanupSquad(UUID ownerId) {
        Squad squad = squads.remove(ownerId);

        if (squad != null) {
            removeSquadEntities(squad);
        }

        BossBar bar = bars.remove(ownerId);

        if (bar != null) {
            bar.removeAll();
        }
    }

    private boolean isNullMob(Entity entity) {
        return entity instanceof WitherSkeleton skeleton
                && skeleton.getPersistentDataContainer()
                .has(nullKey, PersistentDataType.BYTE);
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
                    ChatColor.GREEN + "Gave a Totem of Null to "
                            + target.getName() + "."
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
                        ChatColor.YELLOW + target.getName()
                                + " is no longer trusted."
                );
            } else {
                set.add(target.getUniqueId());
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

    // CLEANUP WHEN OWNER LEAVES
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        cleanupSquad(id);
        lastSummonAttempt.remove(id);
    }

    // CLEANUP WHEN OWNER DIES
    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        cleanupSquad(event.getEntity().getUniqueId());
    }

    // CLEANUP WHEN CUSTOM TOTEM POPS
    @EventHandler
    public void onTotemPop(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;

        if (isTotem(player.getInventory().getItemInMainHand())
                || isTotem(player.getInventory().getItemInOffHand())) {
            cleanupSquad(player.getUniqueId());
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
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()
                    && isTotem(player.getInventory().getItemInOffHand())) {
                trySummon(player);
            }
        });
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        Bukkit.getScheduler().runTask(this, () -> {
            if (player.isOnline()
                    && isTotem(player.getInventory().getItemInOffHand())) {
                trySummon(player);
            }
        });
    }

    // ----------------------------------------------------
    // SUMMON MAIN NULL SQUAD
    // ----------------------------------------------------

    private void trySummon(Player owner) {
        if (!isTotem(owner.getInventory().getItemInOffHand())) return;

        long now = System.currentTimeMillis();

        if (now - lastSummonAttempt.getOrDefault(
                owner.getUniqueId(), 0L) < 1500) {
            return;
        }

        lastSummonAttempt.put(owner.getUniqueId(), now);

        Squad current = squads.get(owner.getUniqueId());

        if (current != null) {
            prune(current);

            if (!current.main.isEmpty()
                    || !current.temporary.isEmpty()) {
                return;
            }
        }

        if (remaining(mainCooldowns, owner.getUniqueId()) > 0) return;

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
                if (!owner.isOnline()
                        || !owner.isValid()
                        || squads.get(owner.getUniqueId()) != squad) {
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
                        .2, .2, .2,
                        .02
                );
            }
        }.runTaskTimer(this, 0L, 1L);
    }

    private UUID spawnNull(
            Player owner,
            Location at,
            boolean temporary,
            Squad squad
    ) {
        if (!owner.isOnline()
                || squads.get(owner.getUniqueId()) != squad) {
            return null;
        }

        Location spawn = at.clone();

        spawn.setY(Math.max(
                spawn.getY(),
                owner.getWorld().getHighestBlockYAt(spawn) + 1
        ));

        WitherSkeleton skeleton = owner.getWorld().spawn(
                spawn,
                WitherSkeleton.class,
                mob -> {
                    mob.setCustomName(
                            ChatColor.DARK_PURPLE + "NULL "
                                    + ChatColor.GRAY + "dsnjfinu23fa"
                    );

                    mob.setCustomNameVisible(true);
                    mob.setCanPickupItems(false);
                    mob.setRemoveWhenFarAway(false);
                    mob.setPersistent(true);
                    mob.setSilent(true);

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
                            1,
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

                    if (mob.getAttribute(Attribute.MAX_HEALTH) != null) {
                        mob.getAttribute(Attribute.MAX_HEALTH)
                                .setBaseValue(40.0);
                    }

                    mob.setHealth(40.0);
                }
        );

        if (temporary) {
            squad.temporary.add(skeleton.getUniqueId());
        } else {
            squad.main.add(skeleton.getUniqueId());
        }

        return skeleton.getUniqueId();
    }

    private ItemStack enchantArmor(Material type) {
        ItemStack item = new ItemStack(type);
        item.addEnchantment(Enchantment.PROTECTION, 3);
        return item;
    }

    // ----------------------------------------------------
    // NULL FRIENDLY FIRE PROTECTION
    // ----------------------------------------------------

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
    public void onDamage(EntityDamageByEntityEvent event) {

        // Cannon skulls are visual projectiles.
        // Area damage is applied separately once per wave.
        if (event.getDamager() instanceof WitherSkull skull
                && skull.getPersistentDataContainer()
                .has(cannonKey, PersistentDataType.BYTE)) {
            event.setCancelled(true);
            return;
        }

        UUID attackerOwner = ownerOf(event.getDamager());

        if (attackerOwner == null) return;

        if (event.getEntity() instanceof Player victim) {
            if (victim.getUniqueId().equals(attackerOwner)
                    || isTrusted(attackerOwner, victim.getUniqueId())) {
                event.setCancelled(true);
            }
        }

        UUID victimOwner = ownerOf(event.getEntity());

        if (victimOwner != null
                && (victimOwner.equals(attackerOwner)
                || isTrusted(attackerOwner, victimOwner))) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onOwnerAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player owner)) return;
        if (!(event.getEntity() instanceof LivingEntity target)) return;

        if (target instanceof Player playerTarget
                && (playerTarget.getUniqueId().equals(owner.getUniqueId())
                || isTrusted(owner.getUniqueId(), playerTarget.getUniqueId()))) {
            return;
        }

        if (isNullMob(target)
                && owner.getUniqueId().toString().equals(
                target.getPersistentDataContainer().get(
                        ownerKey,
                        PersistentDataType.STRING
                ))) {
            return;
        }

        Squad squad = squads.get(owner.getUniqueId());
        if (squad == null) return;

        prune(squad);

        for (UUID id : allIds(squad)) {
            Entity entity = Bukkit.getEntity(id);

            if (entity instanceof WitherSkeleton skeleton
                    && skeleton.isValid()
                    && !skeleton.isDead()) {
                skeleton.setTarget(target);
            }
        }
    }

    @EventHandler
    public void onNullDeath(EntityDeathEvent event) {
        if (!isNullMob(event.getEntity())) return;

        WitherSkeleton skeleton = (WitherSkeleton) event.getEntity();

        event.getDrops().clear();
        event.setDroppedExp(0);

        UUID owner = ownerOf(skeleton);
        if (owner == null) return;

        Squad squad = squads.get(owner);
        if (squad == null) return;

        boolean temporary = skeleton.getPersistentDataContainer()
                .getOrDefault(
                        temporaryKey,
                        PersistentDataType.BYTE,
                        (byte) 0
                ) == 1;

        (temporary ? squad.temporary : squad.main)
                .remove(skeleton.getUniqueId());

        if (!temporary) {
            Bukkit.broadcastMessage(
                    ChatColor.DARK_PURPLE + "dsnjfinu23fa was slain."
            );

            prune(squad);

            if (squad.main.isEmpty()) {
                long until = System.currentTimeMillis() + 120_000L;
                mainCooldowns.put(owner, until);

                showCooldown(owner, until, "Null Summoning");
            }
        }
    }

    @EventHandler
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (!isNullMob(event.getEntity())) return;

        WitherSkeleton skeleton = (WitherSkeleton) event.getEntity();
        UUID owner = ownerOf(skeleton);

        if (event.getTarget() instanceof Player target
                && (owner == null
                || target.getUniqueId().equals(owner)
                || isTrusted(owner, target.getUniqueId()))) {
            event.setCancelled(true);
        }

        if (isNullMob(event.getTarget())
                && owner != null
                && owner.equals(ownerOf(event.getTarget()))) {
            event.setCancelled(true);
        }
    }

    // ----------------------------------------------------
    // NULL FOLLOWING SYSTEM
    // ----------------------------------------------------

    private void tickSquads() {
        for (Squad squad : squads.values()) {
            Player owner = Bukkit.getPlayer(squad.owner);

            if (owner == null || !owner.isOnline()) {
                cleanupSquad(squad.owner);
                continue;
            }

            prune(squad);

            for (UUID id : allIds(squad)) {
                Entity entity = Bukkit.getEntity(id);

                if (!(entity instanceof WitherSkeleton skeleton)
                        || !skeleton.isValid()
                        || skeleton.isDead()) {
                    continue;
                }

                if (!skeleton.getWorld().equals(owner.getWorld())) {
                    skeleton.teleport(owner.getLocation());
                    continue;
                }

                if (skeleton.getTarget() instanceof Player target
                        && (target.getUniqueId().equals(owner.getUniqueId())
                        || isTrusted(owner.getUniqueId(), target.getUniqueId()))) {
                    skeleton.setTarget(null);
                }

                if (skeleton.getTarget() == null) {
                    double distance = skeleton.getLocation()
                            .distanceSquared(owner.getLocation());

                    if (distance > TELEPORT_DISTANCE * TELEPORT_DISTANCE) {
                        Location back = owner.getLocation().clone().add(
                                (Math.random() - .5) * 4,
                                0,
                                (Math.random() - .5) * 4
                        );

                        back.setY(
                                owner.getWorld().getHighestBlockYAt(back) + 1
                        );

                        skeleton.teleport(back);
                        skeleton.getPathfinder().stopPathfinding();

                    } else if (distance > FOLLOW_DISTANCE * FOLLOW_DISTANCE) {
                        skeleton.getPathfinder().moveTo(
                                owner.getLocation(),
                                1.2
                        );

                    } else {
                        // Stop pathfinding when close to prevent wandering.
                        skeleton.getPathfinder().stopPathfinding();
                        skeleton.setVelocity(new Vector(0, 0, 0));
                    }
                }

                // Self-heal when badly injured.
                if (skeleton.getHealth() <= skeleton.getMaxHealth() * .5) {
                    skeleton.swingMainHand();

                    skeleton.setHealth(Math.min(
                            skeleton.getMaxHealth(),
                            skeleton.getHealth() + 8
                    ));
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

    // ----------------------------------------------------
    // ABILITY ACTIVATION
    // ----------------------------------------------------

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

    // ----------------------------------------------------
    // WITHER CANNON
    // 20 WAVES, 48 SKULLS EACH, 30 BLOCK RADIUS
    // ----------------------------------------------------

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
                System.currentTimeMillis() + 90_000L
        );

        cannonEnds.put(
                id,
                System.currentTimeMillis() + CANNON_DURATION_MS
        );

        owner.sendMessage(
                ChatColor.DARK_PURPLE + "WITHER CANNON ACTIVATED!"
        );

        owner.getWorld().playSound(
                owner.getLocation(),
                Sound.ENTITY_WITHER_SHOOT,
                .8f,
                .7f
        );

        final int[] wave = {0};

        Bukkit.getScheduler().runTaskTimer(this, task -> {

            if (!owner.isOnline()
                    || !owner.isValid()
                    || wave[0] >= CANNON_WAVES) {
                task.cancel();
                return;
            }

            int currentWave = wave[0]++;

            spawnCannonWave(owner, currentWave);

            if (wave[0] == CANNON_WAVES) {
                owner.sendMessage(
                        ChatColor.DARK_PURPLE + "WITHER CANNON FINISHED!"
                );
            }

        }, 0L, CANNON_INTERVAL);

        showCooldown(id, cannonCooldowns.get(id), "Wither Cannon");
    }

    private void spawnCannonWave(Player owner, int wave) {
        World world = owner.getWorld();
        Location center = owner.getLocation();

        double rotation = wave * 0.37;

        // Spawn 48 skulls spread across the full 30-block circle.
        for (int i = 0; i < CANNON_SKULLS_PER_WAVE; i++) {

            double angle = (2 * Math.PI * i / CANNON_SKULLS_PER_WAVE)
                    + rotation;

            double radius = CANNON_RADIUS
                    * Math.sqrt((i + 0.5) / CANNON_SKULLS_PER_WAVE);

            double x = Math.cos(angle) * radius;
            double z = Math.sin(angle) * radius;

            Location ground = center.clone().add(x, 0, z);

            int groundY = world.getHighestBlockYAt(ground);

            Location spawn = new Location(
                    world,
                    ground.getX(),
                    groundY + 22,
                    ground.getZ()
            );

            WitherSkull skull = world.spawn(
                    spawn,
                    WitherSkull.class,
                    projectile -> {
                        projectile.setShooter(owner);
                        projectile.setYield(0);
                        projectile.setIsIncendiary(false);
                        projectile.setGravity(true);

                        projectile.getPersistentDataContainer().set(
                                cannonKey,
                                PersistentDataType.BYTE,
                                (byte) 1
                        );
                    }
            );

            skull.setVelocity(new Vector(0, -0.75, 0));
        }

        // Every enemy inside the radius is hit, not just skull collision targets.
        damageCannonRadius(owner);

        world.playSound(
                center,
                Sound.ENTITY_WITHER_SHOOT,
                .5f,
                .65f + (wave * .015f)
        );

        world.spawnParticle(
                Particle.SMOKE,
                center,
                12,
                1.0,
                .5,
                1.0,
                .02
        );
    }

    // GUARANTEED AREA DAMAGE EVERY WAVE
    private void damageCannonRadius(Player owner) {
        Location center = owner.getLocation();
        World world = owner.getWorld();

        for (Entity entity : world.getNearbyEntities(
                center,
                CANNON_RADIUS,
                128,
                CANNON_RADIUS
        )) {

            if (!(entity instanceof LivingEntity victim)) continue;
            if (victim.isDead() || !victim.isValid()) continue;

            double dx = victim.getLocation().getX() - center.getX();
            double dz = victim.getLocation().getZ() - center.getZ();

            if (dx * dx + dz * dz > CANNON_RADIUS * CANNON_RADIUS) {
                continue;
            }

            if (victim.getUniqueId().equals(owner.getUniqueId())) {
                continue;
            }

            if (victim instanceof Player target
                    && isTrusted(owner.getUniqueId(), target.getUniqueId())) {
                continue;
            }

            UUID victimOwner = ownerOf(victim);

            if (victimOwner != null
                    && (victimOwner.equals(owner.getUniqueId())
                    || isTrusted(owner.getUniqueId(), victimOwner))) {
                continue;
            }

            // 4 hearts of damage per wave.
            victim.damage(8.0, owner);

            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.WITHER,
                    100,
                    1,
                    true,
                    true
            ));

            long end = cannonEnds.getOrDefault(
                    owner.getUniqueId(),
                    System.currentTimeMillis()
            );

            long remainingMs = Math.max(
                    1000L,
                    end - System.currentTimeMillis()
            );

            int remainingTicks = (int) Math.min(
                    Integer.MAX_VALUE,
                    (remainingMs + 49L) / 50L
            );

            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.POISON,
                    remainingTicks,
                    0,
                    true,
                    true
            ));

            victim.addPotionEffect(new PotionEffect(
                    PotionEffectType.WEAKNESS,
                    remainingTicks,
                    0,
                    true,
                    true
            ));

            world.spawnParticle(
                    Particle.WITCH,
                    victim.getLocation().add(0, 1, 0),
                    12,
                    .4,
                    .5,
                    .4,
                    .05
            );
        }
    }

    // DISABLE CANNON SKULL EXPLOSIONS
    @EventHandler
    public void onSkullExplode(ExplosionPrimeEvent event) {
        if (!(event.getEntity() instanceof WitherSkull skull)) return;

        if (!skull.getPersistentDataContainer()
                .has(cannonKey, PersistentDataType.BYTE)) {
            return;
        }

        event.setCancelled(true);
        skull.remove();
    }

    // REMOVE SKULLS ON IMPACT; AREA DAMAGE IS HANDLED PER WAVE
    @EventHandler
    public void onSkullHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof WitherSkull skull)) return;

        if (!skull.getPersistentDataContainer()
                .has(cannonKey, PersistentDataType.BYTE)) {
            return;
        }

        skull.remove();
    }

    // ----------------------------------------------------
    // TEMPORARY NULL ARMY
    // ----------------------------------------------------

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

        Set<UUID> armyIds = ConcurrentHashMap.newKeySet();

        for (int i = 0; i < 20; i++) {
            double angle = 2 * Math.PI * i / 20;

            Location landing = owner.getLocation().clone().add(
                    Math.cos(angle) * 4,
                    0,
                    Math.sin(angle) * 4
            );

            spawnPearlVisual(owner, landing, () -> {
                if (!owner.isOnline()
                        || squads.get(id) != squad) {
                    return;
                }

                UUID spawned = spawnNull(
                        owner,
                        landing,
                        true,
                        squad
                );

                if (spawned != null) {
                    armyIds.add(spawned);
                }
            });
        }

        // Remove ONLY this army after 35 seconds.
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (UUID nullId : new HashSet<>(armyIds)) {
                Entity entity = Bukkit.getEntity(nullId);

                if (entity != null && entity.isValid()) {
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

    // ----------------------------------------------------
    // COOLDOWNS
    // ----------------------------------------------------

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
        if (player == null) return;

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
        Iterator<Map.Entry<UUID, BossBar>> iterator =
                bars.entrySet().iterator();

        while (iterator.hasNext()) {
            Map.Entry<UUID, BossBar> entry = iterator.next();

            UUID owner = entry.getKey();

            long until = Math.max(
                    mainCooldowns.getOrDefault(owner, 0L),
                    Math.max(
                            armyCooldowns.getOrDefault(owner, 0L),
                            cannonCooldowns.getOrDefault(owner, 0L)
                    )
            );

            long left = until - System.currentTimeMillis();

            BossBar bar = entry.getValue();

            if (left <= 0) {
                bar.removeAll();
                iterator.remove();
            } else {
                bar.setTitle(
                        ChatColor.DARK_PURPLE
                                + "Totem Cooldown "
                                + format(left)
                );

                bar.setProgress(
                        Math.max(
                                .01,
                                Math.min(1, left / 240000.0)
                        )
                );
            }
        }
    }
}
