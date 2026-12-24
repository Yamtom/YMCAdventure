package me.yamtom.ymcadventure.core;

import java.io.Closeable;
import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Постійне сховище стану на базі SQLite (WAL mode) з єдиним потоком записів
 * для уникнення {@code SQLITE_BUSY} і гарантованим flush при завершенні сервера.
 */
public final class PersistenceManager implements Closeable {

    private static final int SCHEMA_VERSION = 1;

    private final File dbFile;
    private final Logger logger;
    private final ExecutorService dbExecutor;
    private Connection connection;
    private volatile Thread databaseThread;

    public PersistenceManager(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger;
        this.dbExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "AdventureEvents-SQLite");
            t.setDaemon(true);
            databaseThread = t;
            return t;
        });
    }

    public void open() {
        runSync(() -> {
            File parent = dbFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try {
                Class.forName("org.sqlite.JDBC");
            } catch (ClassNotFoundException ignored) {
                // Автоматична реєстрація через JDBC ServiceLoader
            }
            String url = "jdbc:sqlite:" + dbFile.getAbsolutePath();
            connection = DriverManager.getConnection(url);
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA foreign_keys=ON;");
                st.execute("PRAGMA busy_timeout=5000;");
            }
            migrate();
            return null;
        });
    }

    private void migrate() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("""
                    CREATE TABLE IF NOT EXISTS schema_version (
                        version INTEGER PRIMARY KEY,
                        applied_utc INTEGER NOT NULL
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS event_state (
                        event_id TEXT PRIMARY KEY,
                        lifecycle_state TEXT NOT NULL,
                        current_phase_id TEXT NOT NULL,
                        phase_started_utc INTEGER NOT NULL,
                        epilogue_fired INTEGER NOT NULL DEFAULT 0,
                        override_mode TEXT NOT NULL DEFAULT 'AUTO',
                        locked_scaling_json TEXT NOT NULL DEFAULT '{}',
                        updated_utc INTEGER NOT NULL
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS settlement_state (
                        settlement_id TEXT PRIMARY KEY,
                        name TEXT,
                        world TEXT,
                        center_x INTEGER,
                        center_y INTEGER,
                        center_z INTEGER,
                        discovered INTEGER NOT NULL DEFAULT 0,
                        discovered_utc INTEGER,
                        discovered_by_uuid TEXT,
                        storage_json TEXT NOT NULL DEFAULT '{}',
                        phase_progress_json TEXT NOT NULL DEFAULT '{}',
                        unlocked_npcs_json TEXT NOT NULL DEFAULT '[]',
                        placed_initial INTEGER NOT NULL DEFAULT 0
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS player_activity (
                        player_uuid TEXT PRIMARY KEY,
                        last_name TEXT NOT NULL,
                        first_seen_utc INTEGER NOT NULL,
                        last_seen_utc INTEGER NOT NULL,
                        starter_letter_given INTEGER NOT NULL DEFAULT 0,
                        contracts_completed INTEGER NOT NULL DEFAULT 0,
                        rewards_claimed_json TEXT NOT NULL DEFAULT '[]'
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS contract_completions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        event_id TEXT NOT NULL,
                        contract_id TEXT NOT NULL,
                        player_uuid TEXT NOT NULL,
                        amount INTEGER NOT NULL DEFAULT 1,
                        completed_utc INTEGER NOT NULL
                    )
                    """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_cc_player_contract ON contract_completions(player_uuid, contract_id)");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS pending_deliveries (
                        event_id TEXT NOT NULL,
                        player_uuid TEXT NOT NULL,
                        delivery_id TEXT NOT NULL,
                        payload TEXT NOT NULL,
                        committed INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(event_id, player_uuid)
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS founder_snapshots (
                        event_id TEXT PRIMARY KEY,
                        eligible_json TEXT NOT NULL,
                        contributors_json TEXT NOT NULL
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS player_quest_progress (
                        player_uuid TEXT NOT NULL,
                        quest_id TEXT NOT NULL,
                        progress INTEGER NOT NULL DEFAULT 0,
                        goal INTEGER NOT NULL DEFAULT 1,
                        completed INTEGER NOT NULL DEFAULT 0,
                        fragments_json TEXT NOT NULL DEFAULT '[]',
                        updated_utc INTEGER NOT NULL,
                        PRIMARY KEY (player_uuid, quest_id)
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS ledger_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        ts_utc INTEGER NOT NULL,
                        event_id TEXT NOT NULL,
                        settlement_id TEXT NOT NULL,
                        module TEXT NOT NULL,
                        actor_uuid TEXT,
                        item_key TEXT NOT NULL,
                        category TEXT,
                        amount INTEGER NOT NULL,
                        ref_id TEXT
                    )
                    """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_ledger_set_ts ON ledger_history(settlement_id, ts_utc)");
            st.execute("""
                    CREATE TABLE IF NOT EXISTS construction_queue (
                        project_id TEXT PRIMARY KEY,
                        settlement_id TEXT NOT NULL,
                        structure_type TEXT NOT NULL,
                        origin_x INTEGER NOT NULL,
                        origin_y INTEGER NOT NULL,
                        origin_z INTEGER NOT NULL,
                        rotation INTEGER NOT NULL DEFAULT 0,
                        stage_index INTEGER NOT NULL DEFAULT 0,
                        target_stage INTEGER NOT NULL DEFAULT 0,
                        state TEXT NOT NULL,
                        next_transition_utc INTEGER,
                        step_cursor INTEGER NOT NULL DEFAULT 0,
                        failed_attempts INTEGER NOT NULL DEFAULT 0,
                        last_error TEXT
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS npc_registry (
                        npc_role TEXT PRIMARY KEY,
                        settlement_id TEXT NOT NULL,
                        entity_uuid TEXT,
                        world TEXT NOT NULL,
                        anchor_x REAL NOT NULL,
                        anchor_y REAL NOT NULL,
                        anchor_z REAL NOT NULL,
                        spawned INTEGER NOT NULL DEFAULT 0
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS settlement_name_votes (
                        player_uuid TEXT PRIMARY KEY,
                        proposed_name TEXT NOT NULL,
                        voted_utc INTEGER NOT NULL
                    )
                    """);
            st.execute("""
                    CREATE TABLE IF NOT EXISTS plot_snapshots (
                        project_id TEXT PRIMARY KEY,
                        baseline_json TEXT NOT NULL,
                        updated_utc INTEGER NOT NULL
                    )
                    """);
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT OR IGNORE INTO schema_version(version, applied_utc) VALUES(?, ?)")) {
                ps.setInt(1, SCHEMA_VERSION);
                ps.setLong(2, Instant.now().getEpochSecond());
                ps.executeUpdate();
            }
        }
    }

    public <T> T runSync(Callable<T> task) {
        if (Thread.currentThread() == databaseThread) {
            try {
                return task.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("Помилка SQLite", e);
            }
        }
        Future<T> future = dbExecutor.submit(task);
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return future.get();
                } catch (InterruptedException e) {
                    // Виклик має дочекатися результату, щоб не відкотити інвентар після успішного COMMIT.
                    interrupted = true;
                }
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException("Помилка SQLite: " + e.getCause().getMessage(), e.getCause());
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    public <T> T transaction(Callable<T> work) {
        return runSync(() -> {
            if (!connection.getAutoCommit()) return work.call();
            connection.setAutoCommit(false);
            boolean transactionEnded = false;
            try {
                T result = work.call();
                connection.commit();
                transactionEnded = true;
                return result;
            } catch (Exception | Error error) {
                try {
                    connection.rollback();
                    transactionEnded = true;
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                    try {
                        connection.close();
                    } catch (SQLException closeError) {
                        error.addSuppressed(closeError);
                    }
                }
                throw error;
            } finally {
                if (transactionEnded) connection.setAutoCommit(true);
            }
        });
    }

    public void runAsync(Runnable task) {
        dbExecutor.submit(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                logger.log(Level.SEVERE, "Помилка асинхронного запису SQLite", t);
            }
        });
    }

    public void flush() {
        runSync(() -> null);
    }

    public record EventStateRecord(
            String eventId,
            EventLifecycleState lifecycleState,
            String currentPhaseId,
            long phaseStartedUtc,
            boolean epilogueFired,
            String overrideMode,
            String lockedScalingJson,
            long updatedUtc
    ) {}

    public Optional<EventStateRecord> loadEventState(String eventId) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT event_id, lifecycle_state, current_phase_id, phase_started_utc, epilogue_fired, override_mode, locked_scaling_json, updated_utc FROM event_state WHERE event_id = ?")) {
                ps.setString(1, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(new EventStateRecord(
                            rs.getString(1),
                            EventLifecycleState.valueOf(rs.getString(2)),
                            rs.getString(3),
                            rs.getLong(4),
                            rs.getInt(5) != 0,
                            rs.getString(6),
                            rs.getString(7),
                            rs.getLong(8)
                    ));
                }
            }
        });
    }

    public void saveEventState(EventStateRecord rec) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO event_state(event_id, lifecycle_state, current_phase_id, phase_started_utc, epilogue_fired, override_mode, locked_scaling_json, updated_utc)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(event_id) DO UPDATE SET
                        lifecycle_state = excluded.lifecycle_state,
                        current_phase_id = excluded.current_phase_id,
                        phase_started_utc = excluded.phase_started_utc,
                        epilogue_fired = excluded.epilogue_fired,
                        override_mode = excluded.override_mode,
                        locked_scaling_json = excluded.locked_scaling_json,
                        updated_utc = excluded.updated_utc
                    """)) {
                ps.setString(1, rec.eventId());
                ps.setString(2, rec.lifecycleState().name());
                ps.setString(3, rec.currentPhaseId());
                ps.setLong(4, rec.phaseStartedUtc());
                ps.setInt(5, rec.epilogueFired() ? 1 : 0);
                ps.setString(6, rec.overrideMode());
                ps.setString(7, rec.lockedScalingJson());
                ps.setLong(8, rec.updatedUtc());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public record SettlementRecord(
            String settlementId,
            String name,
            String world,
            Integer centerX,
            Integer centerY,
            Integer centerZ,
            boolean discovered,
            Long discoveredUtc,
            String discoveredByUuid,
            String storageJson,
            String phaseProgressJson,
            String unlockedNpcsJson,
            boolean placedInitial
    ) {}

    public Optional<SettlementRecord> loadSettlement(String settlementId) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT settlement_id, name, world, center_x, center_y, center_z,
                           discovered, discovered_utc, discovered_by_uuid,
                           storage_json, phase_progress_json, unlocked_npcs_json, placed_initial
                    FROM settlement_state WHERE settlement_id = ?
                    """)) {
                ps.setString(1, settlementId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return Optional.empty();
                    return Optional.of(new SettlementRecord(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            optInt(rs, 4),
                            optInt(rs, 5),
                            optInt(rs, 6),
                            rs.getInt(7) != 0,
                            optLong(rs, 8),
                            rs.getString(9),
                            rs.getString(10),
                            rs.getString(11),
                            rs.getString(12),
                            rs.getInt(13) != 0
                    ));
                }
            }
        });
    }

    public void saveSettlement(SettlementRecord rec) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO settlement_state(
                        settlement_id, name, world, center_x, center_y, center_z,
                        discovered, discovered_utc, discovered_by_uuid,
                        storage_json, phase_progress_json, unlocked_npcs_json, placed_initial
                    ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(settlement_id) DO UPDATE SET
                        name = excluded.name,
                        world = excluded.world,
                        center_x = excluded.center_x,
                        center_y = excluded.center_y,
                        center_z = excluded.center_z,
                        discovered = excluded.discovered,
                        discovered_utc = excluded.discovered_utc,
                        discovered_by_uuid = excluded.discovered_by_uuid,
                        storage_json = excluded.storage_json,
                        phase_progress_json = excluded.phase_progress_json,
                        unlocked_npcs_json = excluded.unlocked_npcs_json,
                        placed_initial = excluded.placed_initial
                    """)) {
                ps.setString(1, rec.settlementId());
                ps.setString(2, rec.name());
                ps.setString(3, rec.world());
                if (rec.centerX() == null) ps.setNull(4, java.sql.Types.INTEGER); else ps.setInt(4, rec.centerX());
                if (rec.centerY() == null) ps.setNull(5, java.sql.Types.INTEGER); else ps.setInt(5, rec.centerY());
                if (rec.centerZ() == null) ps.setNull(6, java.sql.Types.INTEGER); else ps.setInt(6, rec.centerZ());
                ps.setInt(7, rec.discovered() ? 1 : 0);
                if (rec.discoveredUtc() == null) ps.setNull(8, java.sql.Types.INTEGER); else ps.setLong(8, rec.discoveredUtc());
                ps.setString(9, rec.discoveredByUuid());
                ps.setString(10, rec.storageJson());
                ps.setString(11, rec.phaseProgressJson());
                ps.setString(12, rec.unlockedNpcsJson());
                ps.setInt(13, rec.placedInitial() ? 1 : 0);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void recordPlayerSeen(UUID uuid, String lastName, long nowUtc) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO player_activity(player_uuid, last_name, first_seen_utc, last_seen_utc)
                    VALUES(?, ?, ?, ?)
                    ON CONFLICT(player_uuid) DO UPDATE SET
                        last_name = excluded.last_name,
                        last_seen_utc = excluded.last_seen_utc
                    """)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, lastName);
                ps.setLong(3, nowUtc);
                ps.setLong(4, nowUtc);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public int countActivePlayersSince(long sinceUtc) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM player_activity WHERE last_seen_utc >= ?")) {
                ps.setLong(1, sinceUtc);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public boolean isStarterLetterGiven(UUID uuid) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT starter_letter_given FROM player_activity WHERE player_uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && rs.getInt(1) != 0;
                }
            }
        });
    }

    public void markStarterLetterGiven(UUID uuid) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE player_activity SET starter_letter_given = 1 WHERE player_uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void recordContractCompletion(String eventId, String contractId, UUID playerUuid, int amount, long nowUtc) {
        transaction(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO contract_completions(event_id, contract_id, player_uuid, amount, completed_utc) VALUES(?, ?, ?, ?, ?)")) {
                ps.setString(1, eventId);
                ps.setString(2, contractId);
                ps.setString(3, playerUuid.toString());
                ps.setInt(4, amount);
                ps.setLong(5, nowUtc);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE player_activity SET contracts_completed = contracts_completed + 1 WHERE player_uuid = ?")) {
                ps.setString(1, playerUuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public record PendingDelivery(String eventId, UUID player, String id, String payload, boolean committed) {}

    public void prepareDelivery(PendingDelivery delivery) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO pending_deliveries(event_id, player_uuid, delivery_id, payload) VALUES (?, ?, ?, ?)
                    """)) {
                ps.setString(1, delivery.eventId());
                ps.setString(2, delivery.player().toString());
                ps.setString(3, delivery.id());
                ps.setString(4, delivery.payload());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public Optional<PendingDelivery> pendingDelivery(String eventId, UUID player) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT delivery_id, payload, committed FROM pending_deliveries WHERE event_id = ? AND player_uuid = ?
                    """)) {
                ps.setString(1, eventId);
                ps.setString(2, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(new PendingDelivery(eventId, player, rs.getString(1),
                            rs.getString(2), rs.getBoolean(3))) : Optional.empty();
                }
            }
        });
    }

    public void commitDelivery(PendingDelivery delivery, Runnable writes) {
        transaction(() -> {
            // Стан квитанції та всі ефекти контракту переходять разом або відкочуються разом.
            if (updatePendingDelivery(delivery, "UPDATE pending_deliveries SET committed = 1 "
                    + "WHERE event_id = ? AND player_uuid = ? AND delivery_id = ? AND committed = 0") == 1) {
                writes.run();
            }
            return null;
        });
    }

    public void clearDelivery(PendingDelivery delivery) {
        runSync(() -> updatePendingDelivery(delivery,
                "DELETE FROM pending_deliveries WHERE event_id = ? AND player_uuid = ? AND delivery_id = ?"));
    }

    private int updatePendingDelivery(PendingDelivery delivery, String sql) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, delivery.eventId());
            ps.setString(2, delivery.player().toString());
            ps.setString(3, delivery.id());
            return ps.executeUpdate();
        }
    }

    public Long getLastCompletionTime(UUID playerUuid, String contractId) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT MAX(completed_utc) FROM contract_completions WHERE player_uuid = ? AND contract_id = ?")) {
                ps.setString(1, playerUuid.toString());
                ps.setString(2, contractId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    long v = rs.getLong(1);
                    return rs.wasNull() ? null : v;
                }
            }
        });
    }

    public void recordStoryContribution(String eventId, String taskId, UUID player, long nowUtc) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO contract_completions(event_id, contract_id, player_uuid, amount, completed_utc)
                    SELECT ?, ?, ?, 1, ?
                    WHERE NOT EXISTS (
                        SELECT 1 FROM contract_completions WHERE event_id = ? AND contract_id = ? AND player_uuid = ?
                    )
                    """)) {
                ps.setString(1, eventId);
                ps.setString(2, taskId);
                ps.setString(3, player.toString());
                ps.setLong(4, nowUtc);
                ps.setString(5, eventId);
                ps.setString(6, taskId);
                ps.setString(7, player.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public record FounderSnapshot(Set<String> eligible, Map<String, Integer> contributors) {}

    public FounderSnapshot freezeFounders(String eventId, long cutoffUtc, int threshold) {
        return runSync(() -> {
            try (PreparedStatement check = connection.prepareStatement(
                    "SELECT eligible_json, contributors_json FROM founder_snapshots WHERE event_id = ?")) {
                check.setString(1, eventId);
                try (ResultSet rs = check.executeQuery()) {
                    if (rs.next()) {
                        return new FounderSnapshot(JsonMini.readStringSet(rs.getString(1)), JsonMini.readIntMap(rs.getString(2)));
                    }
                }
            }

            Set<String> eligible = new LinkedHashSet<>();
            Map<String, Integer> contributors = new LinkedHashMap<>();
            try (PreparedStatement select = connection.prepareStatement("""
                    WITH contributions(player_uuid, task) AS (
                        SELECT player_uuid, contract_id FROM contract_completions
                        WHERE event_id = ? AND completed_utc < ?
                        UNION
                        SELECT discovered_by_uuid, 'story:outpost' FROM settlement_state
                        WHERE ? = 'first_settlement' AND settlement_id = 'first_outpost' AND discovered_utc < ?
                        UNION
                        SELECT player_uuid, 'story:diary' FROM player_quest_progress
                        WHERE ? = 'first_settlement' AND quest_id = 'a_forgotten_history' AND progress > 0 AND updated_utc < ?
                    )
                    SELECT c.player_uuid, a.last_name, COUNT(*) AS completions
                    FROM contributions c JOIN player_activity a ON a.player_uuid = c.player_uuid
                    GROUP BY c.player_uuid, a.last_name
                    ORDER BY completions DESC, a.last_name, c.player_uuid
                    """)) {
                select.setString(1, eventId);
                select.setLong(2, cutoffUtc);
                select.setString(3, eventId);
                select.setLong(4, cutoffUtc);
                select.setString(5, eventId);
                select.setLong(6, cutoffUtc);
                try (ResultSet rs = select.executeQuery()) {
                    while (rs.next()) {
                        int completed = rs.getInt("completions");
                        contributors.merge(rs.getString("last_name"), completed, Integer::sum);
                        if (completed >= threshold) eligible.add(rs.getString("player_uuid"));
                    }
                }
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO founder_snapshots(event_id, eligible_json, contributors_json) VALUES (?, ?, ?)")) {
                insert.setString(1, eventId);
                insert.setString(2, JsonMini.toJson(eligible));
                insert.setString(3, JsonMini.toJson(contributors));
                insert.executeUpdate();
            }
            return new FounderSnapshot(eligible, contributors);
        });
    }

    public int countPlayerCompletions(UUID playerUuid) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT contracts_completed FROM player_activity WHERE player_uuid = ?")) {
                ps.setString(1, playerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    public Map<String, Integer> getContributors(int minContracts) {
        return runSync(() -> {
            Map<String, Integer> res = new LinkedHashMap<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT last_name, contracts_completed FROM player_activity WHERE contracts_completed >= ? ORDER BY contracts_completed DESC, last_name ASC")) {
                ps.setInt(1, minContracts);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        res.put(rs.getString(1), rs.getInt(2));
                    }
                }
            }
            return res;
        });
    }

    public String getRewardsClaimedJson(UUID playerUuid) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT rewards_claimed_json FROM player_activity WHERE player_uuid = ?")) {
                ps.setString(1, playerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : "[]";
                }
            }
        });
    }

    public void setRewardsClaimedJson(UUID playerUuid, String json) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE player_activity SET rewards_claimed_json = ? WHERE player_uuid = ?")) {
                ps.setString(1, json);
                ps.setString(2, playerUuid.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void appendLedger(long tsUtc, String eventId, String settlementId, String module,
                             UUID actorUuid, String itemKey, String category, int amount, String refId) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO ledger_history(ts_utc, event_id, settlement_id, module, actor_uuid, item_key, category, amount, ref_id)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setLong(1, tsUtc);
                ps.setString(2, eventId);
                ps.setString(3, settlementId);
                ps.setString(4, module);
                ps.setString(5, actorUuid == null ? null : actorUuid.toString());
                ps.setString(6, itemKey);
                ps.setString(7, category);
                ps.setInt(8, amount);
                ps.setString(9, refId);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public int countLedgerRows() {
        return runSync(() -> {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ledger_history")) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        });
    }

    public record QuestProgressRecord(
            UUID playerUuid,
            String questId,
            int progress,
            int goal,
            boolean completed,
            String fragmentsJson,
            long updatedUtc
    ) {}

    public Optional<QuestProgressRecord> loadQuestProgress(UUID playerUuid, String questId) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT player_uuid, quest_id, progress, goal, completed, fragments_json, updated_utc FROM player_quest_progress WHERE player_uuid = ? AND quest_id = ?")) {
                ps.setString(1, playerUuid.toString());
                ps.setString(2, questId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return Optional.empty();
                    return Optional.of(new QuestProgressRecord(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getInt(3),
                            rs.getInt(4),
                            rs.getInt(5) != 0,
                            rs.getString(6),
                            rs.getLong(7)
                    ));
                }
            }
        });
    }

    public void saveQuestProgress(QuestProgressRecord r) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO player_quest_progress(player_uuid, quest_id, progress, goal, completed, fragments_json, updated_utc)
                    VALUES(?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(player_uuid, quest_id) DO UPDATE SET
                        progress = excluded.progress,
                        goal = excluded.goal,
                        completed = excluded.completed,
                        fragments_json = excluded.fragments_json,
                        updated_utc = excluded.updated_utc
                    """)) {
                ps.setString(1, r.playerUuid().toString());
                ps.setString(2, r.questId());
                ps.setInt(3, r.progress());
                ps.setInt(4, r.goal());
                ps.setInt(5, r.completed() ? 1 : 0);
                ps.setString(6, r.fragmentsJson());
                ps.setLong(7, r.updatedUtc());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public record ConstructionRecord(
            String projectId,
            String settlementId,
            String structureType,
            int originX,
            int originY,
            int originZ,
            int rotation,
            int stageIndex,
            int targetStage,
            String state,
            Long nextTransitionUtc,
            int stepCursor,
            int failedAttempts,
            String lastError
    ) {}

    public List<ConstructionRecord> loadAllConstructions(String settlementId) {
        return runSync(() -> {
            List<ConstructionRecord> list = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT project_id, settlement_id, structure_type, origin_x, origin_y, origin_z,
                           rotation, stage_index, target_stage, state, next_transition_utc,
                           step_cursor, failed_attempts, last_error
                    FROM construction_queue WHERE settlement_id = ? ORDER BY project_id ASC
                    """)) {
                ps.setString(1, settlementId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new ConstructionRecord(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getInt(4),
                                rs.getInt(5),
                                rs.getInt(6),
                                rs.getInt(7),
                                rs.getInt(8),
                                rs.getInt(9),
                                rs.getString(10),
                                optLong(rs, 11),
                                rs.getInt(12),
                                rs.getInt(13),
                                rs.getString(14)
                        ));
                    }
                }
            }
            return list;
        });
    }

    public void saveConstruction(ConstructionRecord r) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO construction_queue(
                        project_id, settlement_id, structure_type, origin_x, origin_y, origin_z,
                        rotation, stage_index, target_stage, state, next_transition_utc,
                        step_cursor, failed_attempts, last_error
                    ) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(project_id) DO UPDATE SET
                        stage_index = excluded.stage_index,
                        target_stage = excluded.target_stage,
                        state = excluded.state,
                        next_transition_utc = excluded.next_transition_utc,
                        step_cursor = excluded.step_cursor,
                        failed_attempts = excluded.failed_attempts,
                        last_error = excluded.last_error
                    """)) {
                ps.setString(1, r.projectId());
                ps.setString(2, r.settlementId());
                ps.setString(3, r.structureType());
                ps.setInt(4, r.originX());
                ps.setInt(5, r.originY());
                ps.setInt(6, r.originZ());
                ps.setInt(7, r.rotation());
                ps.setInt(8, r.stageIndex());
                ps.setInt(9, r.targetStage());
                ps.setString(10, r.state());
                if (r.nextTransitionUtc() == null) ps.setNull(11, java.sql.Types.INTEGER);
                else ps.setLong(11, r.nextTransitionUtc());
                ps.setInt(12, r.stepCursor());
                ps.setInt(13, r.failedAttempts());
                ps.setString(14, r.lastError());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public void savePlotSnapshot(String projectId, String baselineJson, long nowUtc) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO plot_snapshots(project_id, baseline_json, updated_utc)
                    VALUES(?, ?, ?)
                    ON CONFLICT(project_id) DO UPDATE SET
                        baseline_json = excluded.baseline_json,
                        updated_utc = excluded.updated_utc
                    """)) {
                ps.setString(1, projectId);
                ps.setString(2, baselineJson);
                ps.setLong(3, nowUtc);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public Optional<String> loadPlotSnapshot(String projectId) {
        return runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT baseline_json FROM plot_snapshots WHERE project_id = ?")) {
                ps.setString(1, projectId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
                }
            }
        });
    }

    public void recordNameVote(UUID playerUuid, String proposedName, long nowUtc) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO settlement_name_votes(player_uuid, proposed_name, voted_utc)
                    VALUES(?, ?, ?)
                    ON CONFLICT(player_uuid) DO UPDATE SET
                        proposed_name = excluded.proposed_name,
                        voted_utc = excluded.voted_utc
                    """)) {
                ps.setString(1, playerUuid.toString());
                ps.setString(2, proposedName);
                ps.setLong(3, nowUtc);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public static String normalizeNameVote(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("(?U)\\s+", " ").strip();
    }

    public Map<String, Integer> tallyNameVotes() {
        return tallyNameVotes(Long.MIN_VALUE, Long.MAX_VALUE);
    }

    public Map<String, Integer> tallyNameVotes(long openUtc, long closeUtc) {
        return runSync(() -> {
            record Candidate(String display, int count, long firstVote) {}
            Map<String, Candidate> groups = new LinkedHashMap<>();
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT proposed_name, voted_utc FROM settlement_name_votes
                    WHERE voted_utc >= ? AND voted_utc < ? ORDER BY voted_utc, player_uuid
                    """)) {
                ps.setLong(1, openUtc);
                ps.setLong(2, closeUtc);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String display = normalizeNameVote(rs.getString(1));
                        if (display.isEmpty()) continue;
                        String key = display.toLowerCase(Locale.ROOT);
                        Candidate vote = new Candidate(display, 1, rs.getLong(2));
                        groups.merge(key, vote, (first, next) ->
                                new Candidate(first.display(), first.count() + 1, first.firstVote()));
                    }
                }
            }
            Map<String, Integer> tally = new LinkedHashMap<>();
            groups.values().stream()
                    .sorted(Comparator.comparingInt(Candidate::count).reversed()
                            .thenComparingLong(Candidate::firstVote).thenComparing(Candidate::display))
                    .forEach(candidate -> tally.put(candidate.display(), candidate.count()));
            return tally;
        });
    }

    public record NpcRecord(
            String role,
            String settlementId,
            String entityUuid,
            String world,
            double anchorX,
            double anchorY,
            double anchorZ,
            boolean spawned
    ) {}

    public void saveNpcRecord(NpcRecord r) {
        runSync(() -> {
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO npc_registry(npc_role, settlement_id, entity_uuid, world, anchor_x, anchor_y, anchor_z, spawned)
                    VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(npc_role) DO UPDATE SET
                        entity_uuid = excluded.entity_uuid,
                        world = excluded.world,
                        anchor_x = excluded.anchor_x,
                        anchor_y = excluded.anchor_y,
                        anchor_z = excluded.anchor_z,
                        spawned = excluded.spawned
                    """)) {
                ps.setString(1, r.role());
                ps.setString(2, r.settlementId());
                ps.setString(3, r.entityUuid());
                ps.setString(4, r.world());
                ps.setDouble(5, r.anchorX());
                ps.setDouble(6, r.anchorY());
                ps.setDouble(7, r.anchorZ());
                ps.setInt(8, r.spawned() ? 1 : 0);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public List<NpcRecord> loadNpcRecords(String settlementId) {
        return runSync(() -> {
            List<NpcRecord> list = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT npc_role, settlement_id, entity_uuid, world, anchor_x, anchor_y, anchor_z, spawned FROM npc_registry WHERE settlement_id = ?")) {
                ps.setString(1, settlementId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new NpcRecord(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getDouble(5),
                                rs.getDouble(6),
                                rs.getDouble(7),
                                rs.getInt(8) != 0
                        ));
                    }
                }
            }
            return list;
        });
    }

    private static Integer optInt(ResultSet rs, int col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Long optLong(ResultSet rs, int col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    @Override
    public void close() {
        try {
            runSync(() -> {
                if (connection != null && !connection.isClosed()) {
                    try (Statement st = connection.createStatement()) {
                        st.execute("PRAGMA wal_checkpoint(PASSIVE);");
                    } catch (SQLException ignored) {
                    }
                    connection.close();
                }
                return null;
            });
        } finally {
            dbExecutor.shutdown();
            try {
                if (!dbExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    dbExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                dbExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
