package com.izaz.boltwagers.wagers.managers;

import com.izaz.boltwagers.wagers.BoltWagersWagers;
import org.bukkit.Bukkit;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.util.UUID;

public class RedisManager {

    private JedisPool pool;
    private final BoltWagersWagers plugin;

    public RedisManager(BoltWagersWagers plugin) {
        this.plugin = plugin;
        connect();
    }

    private void connect() {
        String host = plugin.getConfig().getString("redis.host", "127.0.0.1");
        int port = plugin.getConfig().getInt("redis.port", 6379);
        String password = plugin.getConfig().getString("redis.password", "");

        JedisPoolConfig config = new JedisPoolConfig();
        config.setMaxTotal(10);

        if (password.isEmpty()) {
            pool = new JedisPool(config, host, port, 2000);
        } else {
            pool = new JedisPool(config, host, port, 2000, password);
        }

        startSubscribing();
    }

    private void startSubscribing() {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            while (pool != null && !pool.isClosed()) {
                try (Jedis jedis = pool.getResource()) {
                    redis.clients.jedis.JedisPubSub pubSub = new redis.clients.jedis.JedisPubSub() {
                        @Override
                        public void onMessage(String channel, String message) {
                            if (channel.equals("boltwagers:spectate")) {
                                String[] parts = message.split(":");
                                if (parts.length >= 2) {
                                    String specPlayerName = parts[0];
                                    UUID targetUuid = UUID.fromString(parts[1]);
                                    plugin.getMatchManager().registerSpectateRequest(specPlayerName, targetUuid);
                                }
                            } else if (channel.equals("boltwagers:forceend")) {
                                try {
                                    UUID targetUuid = UUID.fromString(message);
                                    plugin.getMatchManager().forceEndMatch(targetUuid);
                                } catch (Exception ignored) {}
                            }
                        }
                    };
                    jedis.subscribe(pubSub, "boltwagers:spectate", "boltwagers:forceend");
                } catch (Exception e) {
                    if (pool == null || pool.isClosed()) break;
                    plugin.getLogger().warning("Lost connection to Redis, reconnecting in 5 seconds...");
                    try { Thread.sleep(5000); } catch (InterruptedException ignored) { break; }
                }
            }
        });
    }

    public void publishReward(UUID winner, UUID loser, double amount, String currency, String kit) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                // Added kit name and loserId into the message for StatsManager
                String message = winner.toString() + ":" + amount + ":" + currency + ":" + 5.0 + ":" + Bukkit.getOfflinePlayer(loser).getName() + ":" + loser.toString() + ":" + kit;
                jedis.publish("boltwagers:rewards", message);
            }
        });
    }

    public void publishMatchStart(String matchId, String p1Name, String p2Name, String kit, double amount, String currency) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                String message = matchId + ":" + p1Name + ":" + p2Name + ":" + kit + ":" + amount + ":" + currency;
                jedis.publish("boltwagers:matchstart", message);
            }
        });
    }

    public void publishMatchEnd(String matchId) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                jedis.publish("boltwagers:matchend", matchId);
            }
        });
    }

    public String getPendingWager(UUID player) {
        try (Jedis jedis = pool.getResource()) {
            return jedis.get("boltwagers:pending:" + player.toString());
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    public void deletePending(UUID player) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                jedis.del("boltwagers:pending:" + player.toString());
            } catch (Exception ignored) {}
        });
    }

    public boolean claimWagerSync(UUID playerA, UUID playerB) {
        try (Jedis jedis = pool.getResource()) {
            long deleted = jedis.del("boltwagers:pending:" + playerA.toString(), "boltwagers:pending:" + playerB.toString());
            return deleted > 0;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    public void refundWager(UUID playerA, UUID playerB, double amount, String currency) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try (Jedis jedis = pool.getResource()) {
                String message = playerA.toString() + ":" + playerB.toString() + ":" + amount + ":" + currency;
                jedis.publish("boltwagers:refund", message);
            }
        });
    }

    public void disconnect() {
        if (pool != null) {
            pool.close();
        }
    }
}
