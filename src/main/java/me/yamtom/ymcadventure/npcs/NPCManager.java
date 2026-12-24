package me.yamtom.ymcadventure.npcs;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import me.yamtom.ymcadventure.core.PersistenceManager;
import me.yamtom.ymcadventure.settlements.SettlementLocator;
import me.yamtom.ymcadventure.core.PhaseManager;
import me.yamtom.ymcadventure.settlements.SettlementState;

/**
 * Управління 6 ванільними Villager NPC з {@code PersistentDataContainer}-тегами
 * ({@code adventureevents:npc_id}), без залежності від Citizens.
 * Підтримує захист від човнів/вагонеток, дедуплікацію при завантаженні чанків
 * та м'який повідець (&gt;12 блоків від робочої точки).
 */
public final class NPCManager implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
    private static final double LEASH_DISTANCE_SQ = 12.0 * 12.0;

    public interface NpcClickHandler {
        void onNpcClick(Player player, String role, DialogueManager.NpcProfile profile);
    }

    private final JavaPlugin plugin;
    private final PersistenceManager persistence;
    private DialogueManager dialogueManager;
    private PhaseManager phaseManager;
    private final String settlementId;
    private final Logger logger;
    private final NamespacedKey npcKey;
    private final NpcClickHandler clickHandler;
    private final Map<String, UUID> activeEntities = new HashMap<>();

    public NPCManager(
            JavaPlugin plugin,
            PersistenceManager persistence,
            DialogueManager dialogueManager,
            PhaseManager phaseManager,
            String settlementId,
            Logger logger,
            NpcClickHandler clickHandler
    ) {
        this.plugin = plugin;
        this.persistence = persistence;
        this.dialogueManager = dialogueManager;
        this.phaseManager = phaseManager;
        this.settlementId = settlementId;
        this.logger = logger;
        this.npcKey = new NamespacedKey(plugin, "npc_id");
        this.clickHandler = clickHandler;
    }

    public void reloadDependencies(DialogueManager dialogueManager, PhaseManager phaseManager) {
        this.dialogueManager = dialogueManager;
        this.phaseManager = phaseManager;
    }

    /** Перевіряє, чи потрібно повернути NPC на робочу точку (дистанція або дах/яма). */
    static boolean needsLeashTeleport(double distanceSq, double currentY, double anchorY) {
        return distanceSq > LEASH_DISTANCE_SQ || Math.abs(currentY - anchorY) > 2.0;
    }

    public void ensureUnlockedSpawned(World world, String currentPhaseId, boolean discovered) {
        if (world == null || !discovered) return;
        PersistenceManager.SettlementRecord settlement = persistence.loadSettlement(settlementId).orElse(null);
        if (settlement == null || settlement.centerX() == null || settlement.centerY() == null || settlement.centerZ() == null) {
            return;
        }

        Map<String, PersistenceManager.NpcRecord> dbRecords = new HashMap<>();
        for (PersistenceManager.NpcRecord rec : persistence.loadNpcRecords(settlementId)) {
            dbRecords.put(rec.role(), rec);
        }

        List<PersistenceManager.ConstructionRecord> constructions = persistence.loadAllConstructions(settlementId);
        for (DialogueManager.NpcProfile profile : dialogueManager.allProfiles().values()) {
            if (!phaseManager.isPhaseUnlocked(currentPhaseId, profile.unlockedPhase())) {
                continue;
            }
            Location anchor = resolveAnchor(world, settlement, profile, constructions);
            if (!world.isChunkLoaded(anchor.getBlockX() >> 4, anchor.getBlockZ() >> 4)) {
                continue;
            }

            Villager existing = findTrackedEntity(world, profile.role(), dbRecords.get(profile.role()));
            if (existing != null && existing.isValid() && !existing.isDead()) {
                activeEntities.put(profile.role(), existing.getUniqueId());
                // Друга умова знімає з даху або витягує з ями/криниці
                if (needsLeashTeleport(existing.getLocation().distanceSquared(anchor),
                        existing.getLocation().getY(), anchor.getY())) {
                    existing.teleport(anchor);
                }
                continue;
            }

            Villager npc = spawnVillager(world, anchor, profile);
            activeEntities.put(profile.role(), npc.getUniqueId());
            persistence.saveNpcRecord(new PersistenceManager.NpcRecord(
                    profile.role(), settlementId, npc.getUniqueId().toString(),
                    world.getName(), anchor.getX(), anchor.getY(), anchor.getZ(), true
            ));
            logger.info("[NPCManager] Прибув NPC '" + profile.role() + "' на "
                    + anchor.getBlockX() + ", " + anchor.getBlockY() + ", " + anchor.getBlockZ());
        }
    }

    public Optional<String> getNpcRole(Entity entity) {
        if (entity == null) return Optional.empty();
        String role = entity.getPersistentDataContainer().get(npcKey, PersistentDataType.STRING);
        return (role == null || role.isBlank()) ? Optional.empty() : Optional.of(role);
    }

    /** Фермер і Коваль чекають біля криниці, доки їхню споруду не добудовано. */
    public static boolean isCamping(String role, List<PersistenceManager.ConstructionRecord> all) {
        String building = "farmer".equals(role) ? "farm_granary" : "blacksmith".equals(role) ? "blacksmith" : null;
        if (building == null) return false;
        return all.stream().noneMatch(c -> building.equals(c.projectId()) && c.stageIndex() >= 3);
    }

    private Location resolveAnchor(World world, PersistenceManager.SettlementRecord settlement,
                                   DialogueManager.NpcProfile profile,
                                   List<PersistenceManager.ConstructionRecord> all) {
        boolean camping = isCamping(profile.role(), all);
        String buildingId = camping ? "well_plaza" : profile.buildingId();
        double offsetX = camping ? ("farmer".equals(profile.role()) ? 7.5 : 1.5) : profile.offsetX();
        double offsetZ = camping ? ("farmer".equals(profile.role()) ? 4.5 : 6.5) : profile.offsetZ();
        SettlementState.PlotDef plot = SettlementState.BY_ID.get(buildingId);
        int baseX = settlement.centerX() + (plot != null ? plot.dx() : 0);
        int baseZ = settlement.centerZ() + (plot != null ? plot.dz() : 0);
        double x = baseX + offsetX;
        double z = baseZ + offsetZ;
        // Якщо на ділянці вже щось стоїть (руїна, риштування, недобудова), стаємо на підлогу:
        // пошук ґрунту зверху знайшов би дах
        PersistenceManager.ConstructionRecord placed = all.stream()
                .filter(c -> buildingId.equals(c.projectId())
                        && (camping || (plot != null && plot.ruinOnStart()) || c.stageIndex() > 0 || c.targetStage() > 0))
                .findFirst().orElse(null);
        if (placed != null) return new Location(world, x, placed.originY() + 1.0, z);
        int groundY = SettlementLocator.groundY(world, (int) Math.floor(x), (int) Math.floor(z));
        double y = Math.max(settlement.centerY(), groundY + 1.0);
        return new Location(world, x, y, z);
    }

    private Villager findTrackedEntity(World world, String role, PersistenceManager.NpcRecord dbRec) {
        UUID cached = activeEntities.get(role);
        if (cached != null) {
            Entity e = Bukkit.getEntity(cached);
            if (e instanceof Villager v && role.equals(getNpcRole(v).orElse(null))) {
                return v;
            }
        }
        if (dbRec != null && dbRec.entityUuid() != null) {
            try {
                Entity e = Bukkit.getEntity(UUID.fromString(dbRec.entityUuid()));
                if (e instanceof Villager v && role.equals(getNpcRole(v).orElse(null))) {
                    return v;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        // Резервний пошук серед завантажених Villager у світі
        for (Villager v : world.getEntitiesByClass(Villager.class)) {
            if (role.equals(getNpcRole(v).orElse(null))) {
                return v;
            }
        }
        return null;
    }

    private Villager spawnVillager(World world, Location anchor, DialogueManager.NpcProfile profile) {
        Villager v = world.spawn(anchor, Villager.class, ent -> {
            ent.getPersistentDataContainer().set(npcKey, PersistentDataType.STRING, profile.role());
            ent.customName(LEGACY.deserialize(profile.displayName().replace('&', '§')));
            ent.setCustomNameVisible(true);
            ent.setProfession(resolveProfession(profile.profession()));
            ent.setVillagerType(Villager.Type.PLAINS);
            ent.setVillagerLevel(2);
            ent.setInvulnerable(true);
            ent.setPersistent(true);
            ent.setCollidable(false);
            ent.setCanPickupItems(false);
            ent.setSilent(true);
            ent.setAware(true);
        });
        return v;
    }

    private static Villager.Profession resolveProfession(String name) {
        if (name == null) return Villager.Profession.NONE;
        return switch (name.toUpperCase()) {
            case "NITWIT" -> Villager.Profession.NITWIT;
            case "CARTOGRAPHER" -> Villager.Profession.CARTOGRAPHER;
            case "FLETCHER" -> Villager.Profession.FLETCHER;
            case "FARMER" -> Villager.Profession.FARMER;
            case "TOOLSMITH" -> Villager.Profession.TOOLSMITH;
            case "LIBRARIAN" -> Villager.Profession.LIBRARIAN;
            case "MASON" -> Villager.Profession.MASON;
            case "BLACKSMITH", "WEAPONSMITH" -> Villager.Profession.WEAPONSMITH;
            default -> Villager.Profession.NONE;
        };
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Optional<String> roleOpt = getNpcRole(event.getRightClicked());
        if (roleOpt.isEmpty()) return;
        event.setCancelled(true);
        String role = roleOpt.get();
        dialogueManager.profile(role).ifPresent(prof -> clickHandler.onNpcClick(event.getPlayer(), role, prof));
    }

    @EventHandler
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (getNpcRole(event.getEntered()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (getNpcRole(event.getEntity()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        Chunk chunk = event.getChunk();
        List<Entity> loaded = event.getEntities();
        for (Entity e : loaded) {
            Optional<String> roleOpt = getNpcRole(e);
            if (roleOpt.isEmpty()) continue;
            String role = roleOpt.get();
            UUID known = activeEntities.get(role);
            if (known != null && !known.equals(e.getUniqueId())) {
                Entity existing = Bukkit.getEntity(known);
                if (existing != null && existing.isValid() && !existing.isDead()) {
                    e.remove();
                    logger.fine("[NPCManager] Видалено дублікат NPC '" + role + "' у чанку " + chunk.getX() + "," + chunk.getZ());
                    continue;
                }
            }
            activeEntities.put(role, e.getUniqueId());
        }
    }
}
