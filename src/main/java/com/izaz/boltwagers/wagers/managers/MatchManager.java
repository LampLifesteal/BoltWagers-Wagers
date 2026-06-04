package com.izaz.boltwagers.wagers.managers;

import com.izaz.boltwagers.wagers.BoltWagersWagers;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import xyz.refinedev.practice.api.BoltAPI;
import xyz.refinedev.practice.api.kit.IKit;
import xyz.refinedev.practice.api.match.IMatch;
import xyz.refinedev.practice.api.match.meta.IMatchPlayer;
import xyz.refinedev.practice.api.match.MatchAPI;
import xyz.refinedev.practice.api.match.events.core.MatchStartEvent;
import xyz.refinedev.practice.api.match.events.core.MatchWinEvent;
import xyz.refinedev.practice.api.queue.QueueType;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MatchManager implements Listener {

    private final BoltWagersWagers plugin;
    private final Map<UUID, ActiveWager> activeWagers = new HashMap<>();

    private final Map<UUID, PendingJoinData> pendingCache = new HashMap<>();

    private final Queue<PendingMatchData> wagerQueue = new LinkedList<>();
    private PendingMatchData currentPair = null;
    private int timeoutTaskId = -1;

    private static class PendingJoinData {
        UUID sender;
        UUID target;
        String kit;
        double amount;
        String currency;

        PendingJoinData(UUID sender, UUID target, String kit, double amount, String currency) {
            this.sender = sender;
            this.target = target;
            this.kit = kit;
            this.amount = amount;
            this.currency = currency;
        }
    }

    private static class PendingMatchData {
        UUID sender;
        UUID target;
        String kit;
        double amount;
        String currency;

        PendingMatchData(UUID sender, UUID target, String kit, double amount, String currency) {
            this.sender = sender;
            this.target = target;
            this.kit = kit;
            this.amount = amount;
            this.currency = currency;
        }
    }

    private static class ActiveWager {
        UUID playerA;
        UUID playerB;
        double amount;
        String currency;
        String kit;

        ActiveWager(UUID playerA, UUID playerB, double amount, String currency, String kit) {
            this.playerA = playerA;
            this.playerB = playerB;
            this.amount = amount;
            this.currency = currency;
            this.kit = kit;
        }
    }

    private static class SpectateRequest {
        final UUID target;
        final long expiresAt;
        SpectateRequest(UUID target) {
            this.target = target;
            this.expiresAt = System.currentTimeMillis() + 15000; // 15 seconds to connect
        }
    }

    private final Map<String, SpectateRequest> spectateRequests = new ConcurrentHashMap<>();

    public MatchManager(BoltWagersWagers plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void registerSpectateRequest(String spectatorName, UUID targetUuid) {
        spectateRequests.put(spectatorName, new SpectateRequest(targetUuid));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getLogger().info("[DEBUG] Player joined wagers server: " + player.getName());

        if (spectateRequests.containsKey(player.getName())) {
            SpectateRequest req = spectateRequests.remove(player.getName());
            if (System.currentTimeMillis() < req.expiresAt) {
                Player target = Bukkit.getPlayer(req.target);
                if (target != null && target.isOnline() && activeWagers.containsKey(target.getUniqueId())) {
                    IMatch match = BoltAPI.INSTANCE.getMatchAPI().getMatchByPlayer(target);
                    if (match != null) {
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            Bukkit.dispatchCommand(player, "spec " + target.getName());
                        }, 5L);
                        return; // Successfully spectated, don't check for wagers.
                    }
                } else {
                    player.sendMessage(ChatColor.RED + "That player is not currently in a wager match!");
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        plugin.getBungeeUtil().sendToServer(player, plugin.getConfig().getString("kitpvp-server-name", "kitpvp"));
                    }, 40L);
                    return; // Kick them back, don't check wagers.
                }
            } else {
                plugin.getLogger().info("[DEBUG] Ignored expired spectate request for " + player.getName());
            }
        }

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String data = plugin.getRedisManager().getPendingWager(player.getUniqueId());

            if (data == null) {
                plugin.getLogger().info("[DEBUG] No pending wager found for: " + player.getName());
                return;
            }

            plugin.getLogger().info("[DEBUG] Found Redis data for " + player.getName() + ": " + data);
            String[] parts = data.split(":");

            if (parts.length < 5) {
                plugin.getLogger().warning("[DEBUG] Malformed Redis data for " + player.getName());
                return;
            }

            try {
                UUID sender = UUID.fromString(parts[0]);
                UUID target = UUID.fromString(parts[1]);
                String kitName = parts[2];
                double amount = Double.parseDouble(parts[3]);
                String currency = parts[4];

                PendingJoinData joinData = new PendingJoinData(sender, target, kitName, amount, currency);

                Bukkit.getScheduler().runTask(plugin, () -> {
                    UUID myUuid = player.getUniqueId();
                    UUID otherUuid = myUuid.equals(sender) ? target : sender;

                    plugin.getLogger().info("[DEBUG] " + player.getName() + " is the " + (myUuid.equals(sender) ? "SENDER" : "TARGET") + ". Waiting for: " + otherUuid);

                    if (pendingCache.containsKey(otherUuid)) {
                        plugin.getLogger().info("[DEBUG] Both players on server — queuing match: " + player.getName() + " vs " + Bukkit.getPlayer(otherUuid));
                        pendingCache.remove(otherUuid);
                        Player playerSender = Bukkit.getPlayer(sender);
                        Player playerTarget = Bukkit.getPlayer(target);

                        if (playerSender == null || !playerSender.isOnline()) {
                            plugin.getLogger().warning("[DEBUG] Sender is not online!");
                            return;
                        }
                        if (playerTarget == null || !playerTarget.isOnline()) {
                            plugin.getLogger().warning("[DEBUG] Target is not online!");
                            return;
                        }

                        queueWagerMatch(playerSender, playerTarget, kitName, amount, currency);
                    } else {
                        plugin.getLogger().info("[DEBUG] " + player.getName() + " arrived first. Caching.");
                        pendingCache.put(myUuid, joinData);
                    }
                });

            } catch (Exception ex) {
                plugin.getLogger().severe("[DEBUG] Exception parsing wager data for " + player.getName() + ": " + ex.getMessage());
            }
        });
    }

    private void queueWagerMatch(Player playerA, Player playerB, String kitName, double amount, String currency) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean claimed = plugin.getRedisManager().claimWagerSync(playerA.getUniqueId(), playerB.getUniqueId());
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!claimed) {
                    playerA.sendMessage(ChatColor.RED + "Your wager was cancelled because your opponent disconnected.");
                    playerB.sendMessage(ChatColor.RED + "Your wager was cancelled because your opponent disconnected.");
                    return;
                }

                IKit kit = BoltAPI.INSTANCE.getKitAPI().getKit(kitName);
                if (kit == null) {
                    playerA.sendMessage(ChatColor.RED + "Error: Kit '" + kitName + "' not found on Wagers server.");
                    playerB.sendMessage(ChatColor.RED + "Error: Kit '" + kitName + "' not found on Wagers server.");
                    plugin.getRedisManager().refundWager(playerA.getUniqueId(), playerB.getUniqueId(), amount, currency);
                    plugin.getLogger().warning("[DEBUG] Kit '" + kitName + "' not found! Refunding.");
                    return;
                }

                PendingMatchData matchData = new PendingMatchData(playerA.getUniqueId(), playerB.getUniqueId(), kitName, amount, currency);
                wagerQueue.offer(matchData);

                int position = wagerQueue.size();
                plugin.getLogger().info("[DEBUG] Wager queued for " + playerA.getName() + " vs " + playerB.getName() + " (queue position: " + position + ")");

                if (position > 1) {
                    playerA.sendMessage(ChatColor.YELLOW + "Your wager match will start shortly. " + (position - 1) + " pair(s) ahead of you.");
                    playerB.sendMessage(ChatColor.YELLOW + "Your wager match will start shortly. " + (position - 1) + " pair(s) ahead of you.");
                }

                if (currentPair == null) {
                    processNextInQueue();
                }
            });
        });
    }

    private void processNextInQueue() {
        if (wagerQueue.isEmpty()) {
            currentPair = null;
            plugin.getLogger().info("[DEBUG] Wager queue empty. Idle.");
            return;
        }

        currentPair = wagerQueue.poll();
        plugin.getLogger().info("[DEBUG] Processing next wager pair: " + currentPair.sender + " vs " + currentPair.target);

        Player playerA = Bukkit.getPlayer(currentPair.sender);
        Player playerB = Bukkit.getPlayer(currentPair.target);

        if (playerA == null || !playerA.isOnline() || playerB == null || !playerB.isOnline()) {
            plugin.getLogger().warning("[DEBUG] A player in the current pair is offline. Refunding and skipping.");
            plugin.getRedisManager().refundWager(currentPair.sender, currentPair.target, currentPair.amount, currentPair.currency);
            currentPair = null;
            processNextInQueue();
            return;
        }

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            attemptQueueJoin(playerA, playerB, BoltAPI.INSTANCE.getKitAPI().getKit(currentPair.kit), currentPair, 0);
        }, 20L);
    }

    private void attemptQueueJoin(Player playerA, Player playerB, IKit kit, PendingMatchData data, int attempt) {
        if (currentPair != data) {
            plugin.getLogger().info("[DEBUG] attemptQueueJoin aborted: data no longer matches currentPair (likely cancelled by quit).");
            return;
        }

        if (kit == null || !playerA.isOnline() || !playerB.isOnline()) {
            plugin.getLogger().warning("[DEBUG] Aborting queue join — player offline or kit null.");
            plugin.getRedisManager().refundWager(data.sender, data.target, data.amount, data.currency);
            currentPair = null;
            processNextInQueue();
            return;
        }

        plugin.getLogger().info("[DEBUG] Queue join attempt #" + (attempt + 1) + " for " + playerA.getName() + " and " + playerB.getName());

        boolean aQueued = false;
        boolean bQueued = false;
        try {
            aQueued = BoltAPI.INSTANCE.getQueueAPI().joinQueue(playerA, kit, QueueType.PROFILE_UNRANKED);
            bQueued = BoltAPI.INSTANCE.getQueueAPI().joinQueue(playerB, kit, QueueType.PROFILE_UNRANKED);
        } catch (Exception ex) {
            plugin.getLogger().warning("[DEBUG] joinQueue threw an exception: " + ex.getMessage());
        }

        plugin.getLogger().info("[DEBUG] joinQueue results: " + playerA.getName() + "=" + aQueued + " " + playerB.getName() + "=" + bQueued);

        if (!aQueued || !bQueued) {
            BoltAPI.INSTANCE.getQueueAPI().leaveQueue(playerA);
            BoltAPI.INSTANCE.getQueueAPI().leaveQueue(playerB);

            // Attempt fallback using reflection to internal Bolt MatchAPI
            try {
                plugin.getLogger().info("[DEBUG] Attempting fallback reflection to start match...");
                MatchAPI matchAPI = BoltAPI.INSTANCE.getMatchAPI();
                java.lang.reflect.Method method = null;
                for (java.lang.reflect.Method m : matchAPI.getClass().getDeclaredMethods()) {
                    if (m.getName().equals("createSoloUnrankedMatch") && m.getParameterCount() == 3) {
                        method = m;
                        break;
                    }
                }
                if (method != null) {
                    method.setAccessible(true);
                    method.invoke(matchAPI, playerA, playerB, kit);
                    plugin.getLogger().info("[DEBUG] Reflection fallback successful!");
                    aQueued = true;
                    bQueued = true;
                }
            } catch (Exception ex) {
                plugin.getLogger().warning("[DEBUG] Reflection fallback failed.");
                // Attempt console command fallback
                try {
                    plugin.getLogger().info("[DEBUG] Attempting console command fallback...");
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "bolt duel " + playerA.getName() + " " + playerB.getName() + " " + kit.getName());
                    aQueued = true;
                    bQueued = true;
                } catch (Exception ignored) {}
            }

            if (!aQueued || !bQueued) {
                if (attempt < 4) {
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        attemptQueueJoin(playerA, playerB, kit, data, attempt + 1);
                    }, 20L);
                } else {
                    plugin.getLogger().severe("[DEBUG] Queue join failed after 4 attempts. Refunding.");
                    playerA.sendMessage(ChatColor.RED + "Could not start the wager match. Your bet has been refunded.");
                    playerB.sendMessage(ChatColor.RED + "Could not start the wager match. Your bet has been refunded.");
                    plugin.getRedisManager().refundWager(data.sender, data.target, data.amount, data.currency);
                    currentPair = null;
                    processNextInQueue();
                }
                return;
            }
        }

        plugin.getLogger().info("[DEBUG] Both queued. Starting 30s timeout for MatchStartEvent...");
        cancelTimeout();
        timeoutTaskId = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (currentPair != null && currentPair.sender.equals(data.sender)) {
                plugin.getLogger().severe("[DEBUG] 30s timeout hit — match never started for " + data.sender + " vs " + data.target + ". Refunding.");
                BoltAPI.INSTANCE.getQueueAPI().leaveQueue(Bukkit.getPlayer(data.sender));
                BoltAPI.INSTANCE.getQueueAPI().leaveQueue(Bukkit.getPlayer(data.target));
                Player pA = Bukkit.getPlayer(data.sender);
                Player pB = Bukkit.getPlayer(data.target);
                if (pA != null) pA.sendMessage(ChatColor.RED + "Your wager match could not be started in time. Your bet has been refunded.");
                if (pB != null) pB.sendMessage(ChatColor.RED + "Your wager match could not be started in time. Your bet has been refunded.");
                plugin.getRedisManager().refundWager(data.sender, data.target, data.amount, data.currency);
                currentPair = null;
                processNextInQueue();
            }
        }, 600L).getTaskId();
    }

    private void cancelTimeout() {
        if (timeoutTaskId != -1) {
            Bukkit.getScheduler().cancelTask(timeoutTaskId);
            timeoutTaskId = -1;
        }
    }

    @EventHandler
    public void onMatchStart(MatchStartEvent event) {
        if (currentPair == null) return;

        IMatch match = event.getMatch();
        MatchAPI matchAPI = BoltAPI.INSTANCE.getMatchAPI();

        Player pA = Bukkit.getPlayer(currentPair.sender);
        Player pB = Bukkit.getPlayer(currentPair.target);
        if (pA == null || pB == null) return;

        IMatch matchA = matchAPI.getMatchByPlayer(pA);
        IMatch matchB = matchAPI.getMatchByPlayer(pB);

        if (matchA == null || matchB == null) return;
        if (!matchA.getMatchId().equals(match.getMatchId()) || !matchB.getMatchId().equals(match.getMatchId())) return;

        plugin.getLogger().info("[DEBUG] MatchStartEvent confirmed for wager pair: " + currentPair.sender + " vs " + currentPair.target);

        cancelTimeout();

        ActiveWager wager = new ActiveWager(currentPair.sender, currentPair.target, currentPair.amount, currentPair.currency, currentPair.kit);
        activeWagers.put(currentPair.sender, wager);
        activeWagers.put(currentPair.target, wager);

        plugin.getRedisManager().publishMatchStart(match.getMatchId().toString(), pA.getName(), pB.getName(), currentPair.kit, currentPair.amount, currentPair.currency);

        if (pA.isOnline()) pA.sendMessage(ChatColor.translateAlternateColorCodes('&', plugin.getMessageConfig().get("match-started")));
        if (pB.isOnline()) pB.sendMessage(ChatColor.translateAlternateColorCodes('&', plugin.getMessageConfig().get("match-started")));

        currentPair = null;
        processNextInQueue();
    }

    @EventHandler
    public void onMatchWin(MatchWinEvent event) {
        IMatch match = event.getMatch();
        IMatchPlayer winnerMatchPlayer = event.getWinner();
        if (winnerMatchPlayer == null) return;

        Player winner = winnerMatchPlayer.getPlayer();
        if (winner == null) return;

        ActiveWager wager = activeWagers.get(winner.getUniqueId());
        if (wager == null) return;

        plugin.getLogger().info("[DEBUG] MatchWinEvent: winner=" + winner.getName() + " amount=" + wager.amount + " currency=" + wager.currency);

        UUID loserId = wager.playerA.equals(winner.getUniqueId()) ? wager.playerB : wager.playerA;

        activeWagers.remove(wager.playerA);
        activeWagers.remove(wager.playerB);

        plugin.getRedisManager().publishMatchEnd(match.getMatchId().toString());
        plugin.getRedisManager().publishReward(winner.getUniqueId(), loserId, wager.amount, wager.currency, wager.kit);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (winner.isOnline()) {
                plugin.getBungeeUtil().sendToServer(winner, plugin.getConfig().getString("kitpvp-server-name", "kitpvp"));
            }
            Player loser = Bukkit.getPlayer(loserId);
            if (loser != null && loser.isOnline()) {
                plugin.getBungeeUtil().sendToServer(loser, plugin.getConfig().getString("kitpvp-server-name", "kitpvp"));
            }
        }, 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        PendingJoinData joinData = pendingCache.remove(uuid);
        if (joinData != null) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                if (plugin.getRedisManager().claimWagerSync(joinData.sender, joinData.target)) {
                    plugin.getLogger().info("[DEBUG] " + player.getName() + " quit while in pendingCache. Wager successfully claimed for refund.");
                    plugin.getRedisManager().refundWager(joinData.sender, joinData.target, joinData.amount, joinData.currency);
                } else {
                    plugin.getLogger().info("[DEBUG] " + player.getName() + " quit while in pendingCache, but wager was already claimed.");
                }
            });
            return;
        }

        if (currentPair != null && (currentPair.sender.equals(uuid) || currentPair.target.equals(uuid))) {
            plugin.getLogger().info("[DEBUG] " + player.getName() + " quit during active queue processing. Cancelling and refunding.");
            cancelTimeout();
            BoltAPI.INSTANCE.getQueueAPI().leaveQueue(player);
            Player other = Bukkit.getPlayer(currentPair.sender.equals(uuid) ? currentPair.target : currentPair.sender);
            if (other != null) {
                BoltAPI.INSTANCE.getQueueAPI().leaveQueue(other);
                other.sendMessage(ChatColor.RED + "Your wager opponent disconnected. Your bet has been refunded.");
            }
            plugin.getRedisManager().refundWager(currentPair.sender, currentPair.target, currentPair.amount, currentPair.currency);
            currentPair = null;
            processNextInQueue();
            return;
        }

        wagerQueue.removeIf(data -> {
            if (data.sender.equals(uuid) || data.target.equals(uuid)) {
                plugin.getLogger().info("[DEBUG] " + player.getName() + " quit while in wager queue. Removing and refunding.");
                Player other = Bukkit.getPlayer(data.sender.equals(uuid) ? data.target : data.sender);
                if (other != null) other.sendMessage(ChatColor.RED + "Your wager opponent disconnected. Your bet has been refunded.");
                plugin.getRedisManager().refundWager(data.sender, data.target, data.amount, data.currency);
                return true;
            }
            return false;
        });

        if (activeWagers.containsKey(uuid)) {
            plugin.getLogger().info("[DEBUG] " + player.getName() + " disconnected mid-match.");
        }
    }

    public void forceEndMatch(UUID targetUuid) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = Bukkit.getPlayer(targetUuid);
            if (p != null && p.isOnline()) {
                IMatch match = BoltAPI.INSTANCE.getMatchAPI().getMatchByPlayer(p);
                if (match != null) {
                    p.damage(100000.0); // Simple way to force end match in practice
                    plugin.getLogger().info("[DEBUG] Force ended match for " + p.getName());
                } else if (currentPair != null && (currentPair.sender.equals(targetUuid) || currentPair.target.equals(targetUuid))) {
                    cancelTimeout();
                    BoltAPI.INSTANCE.getQueueAPI().leaveQueue(p);
                    Player other = Bukkit.getPlayer(currentPair.sender.equals(targetUuid) ? currentPair.target : currentPair.sender);
                    if (other != null) {
                        BoltAPI.INSTANCE.getQueueAPI().leaveQueue(other);
                        other.sendMessage(ChatColor.RED + "The wager was force-cancelled by an admin. Refunded.");
                    }
                    plugin.getRedisManager().refundWager(currentPair.sender, currentPair.target, currentPair.amount, currentPair.currency);
                    currentPair = null;
                    processNextInQueue();
                }
            }
        });
    }
}
