package com.defender.admin;

import java.io.*;
import java.net.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import org.json.JSONObject;

/**
 * Enhanced AdminServer with coordinated emergency response capabilities
 */
public class AdminServer {
    private static final Logger LOGGER = Logger.getLogger(AdminServer.class.getName());
    
    private final int port;
    private final String sharedToken;
    private ServerSocket serverSocket;
    private final ExecutorService clientPool = Executors.newFixedThreadPool(50);
    private final ConcurrentMap<String, ClientHandler> activeClients = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, AgentInfo> agents = new ConcurrentHashMap<>();
    private volatile boolean running = true;
    private ScheduledExecutorService scheduler;
    
    public AdminServer(int port, String sharedToken) throws IOException {
        this.port = port;
        this.sharedToken = sharedToken;
        this.serverSocket = new ServerSocket(port);
        this.scheduler = Executors.newSingleThreadScheduledExecutor();
        LOGGER.info("Enhanced AdminServer listening on port " + port);
    }
    
    public void start() {
        Thread acceptThread = new Thread(() -> {
            while (running && !serverSocket.isClosed()) {
                try {
                    Socket s = serverSocket.accept();
                    if (running) {
                        clientPool.submit(new ClientHandler(s));
                    } else {
                        s.close();
                    }
                } catch (IOException e) {
                    if (running) {
                        LOGGER.log(Level.SEVERE, "Accept failed", e);
                    }
                }
            }
        }, "Admin-AcceptThread");
        acceptThread.setDaemon(true);
        acceptThread.start();
        
        // Start cleanup task
        scheduler.scheduleAtFixedRate(this::cleanupStaleAgents, 30, 30, TimeUnit.SECONDS);
    }
    
    public void stop() throws IOException {
        running = false;
        if (scheduler != null) {
            scheduler.shutdown();
        }
        if (serverSocket != null && !serverSocket.isClosed()) {
            serverSocket.close();
        }
        clientPool.shutdown();
        try {
            if (!clientPool.awaitTermination(10, TimeUnit.SECONDS)) {
                clientPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            clientPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * Broadcast emergency command to all connected agents
     */
    public void broadcastEmergencyResponse(String originAgentId, String alertType, int fileCount) {
        LOGGER.severe("🚨 BROADCASTING EMERGENCY RESPONSE TO ALL AGENTS");
        LOGGER.severe("Origin: " + originAgentId + ", Alert: " + alertType + ", Files: " + fileCount);
        
        JSONObject emergencyCommand = new JSONObject();
        emergencyCommand.put("type", "emergency_response");
        emergencyCommand.put("command", "execute_emergency");
        emergencyCommand.put("originAgent", originAgentId);
        emergencyCommand.put("alertType", alertType);
        emergencyCommand.put("fileCount", fileCount);
        emergencyCommand.put("timestamp", Instant.now().toEpochMilli());
        
        // Send to all connected agents except the origin
        int sentCount = 0;
        for (Map.Entry<String, ClientHandler> entry : activeClients.entrySet()) {
            if (!entry.getKey().equals(originAgentId)) {
                try {
                    entry.getValue().sendCommand(emergencyCommand);
                    sentCount++;
                    LOGGER.info("Emergency command sent to agent: " + entry.getKey());
                } catch (Exception e) {
                    LOGGER.warning("Failed to send emergency command to agent " + entry.getKey() + ": " + e.getMessage());
                }
            }
        }
        
        LOGGER.severe("Emergency command broadcasted to " + sentCount + " agents");
    }
    
    private void cleanupStaleAgents() {
        if (!running) return;
        Instant cutoff = Instant.now().minusSeconds(120);
        
        Iterator<Map.Entry<String, AgentInfo>> iterator = agents.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, AgentInfo> entry = iterator.next();
            AgentInfo info = entry.getValue();
            if (info.lastSeen.isBefore(cutoff)) {
                iterator.remove();
                activeClients.remove(entry.getKey());
                LOGGER.info("Agent " + entry.getKey() + " considered offline (stale)");
            }
        }
    }
    
    public Collection<AgentInfo> listAgents() {
        return new ArrayList<>(agents.values());
    }
    
    private class ClientHandler implements Runnable {
        private final Socket socket;
        private String agentId = null;
        private BufferedWriter bw;
        
        ClientHandler(Socket socket) {
            this.socket = socket;
        }
        
        /**
         * Send command to this specific agent
         */
        public synchronized void sendCommand(JSONObject command) throws IOException {
            if (bw != null) {
                bw.write(command.toString());
                bw.write("\n");
                bw.flush();
            }
        }
        
        @Override
        public void run() {
            String remote = socket.getRemoteSocketAddress().toString();
            LOGGER.info("Connection from " + remote);
            
            try (BufferedReader br = new BufferedReader(new InputStreamReader(socket.getInputStream()))) {
                bw = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream()));
                socket.setSoTimeout(60000); // 60 second timeout
                
                String line;
                boolean authed = false;
                
                while (running && (line = br.readLine()) != null) {
                    try {
                        JSONObject jo = new JSONObject(line);
                        String type = jo.optString("type", "");
                        
                        if (!authed) {
                            if (!"auth".equals(type)) {
                                sendError("auth required");
                                return;
                            }
                            
                            String token = jo.optString("token", "");
                            agentId = jo.optString("agentId", UUID.randomUUID().toString());
                            
                            if (!sharedToken.equals(token)) {
                                sendError("invalid token");
                                return;
                            }
                            
                            authed = true;
                            agents.put(agentId, new AgentInfo(agentId, remote, Instant.now()));
                            activeClients.put(agentId, this);
                            sendOk("authed");
                            LOGGER.info("Agent authed: " + agentId + " from " + remote);
                            continue;
                        }
                        
                        switch (type) {
                            case "heartbeat":
                                handleHeartbeat(jo);
                                break;
                            case "file_event":
                                handleFileEvent(jo);
                                break;
                            case "stats":
                                handleStats(jo);
                                break;
                            case "alert":
                                handleAlert(jo);
                                break;
                            case "emergency_ack":
                                handleEmergencyAck(jo);
                                break;
                            default:
                                LOGGER.info("Unknown message from " + agentId + ": " + line);
                        }
                        
                    } catch (Exception ex) {
                        LOGGER.log(Level.WARNING, "Bad message: " + line, ex);
                    }
                }
            } catch (IOException e) {
                LOGGER.info("Client disconnected: " + remote + " (" + e.getMessage() + ")");
            } finally {
                if (agentId != null) {
                    agents.remove(agentId);
                    activeClients.remove(agentId);
                    LOGGER.info("Removed agent: " + agentId);
                }
                try {
                    socket.close();
                } catch (IOException ignored) {}
            }
        }
        
        private void sendError(String message) throws IOException {
            JSONObject response = new JSONObject()
                .put("type", "error")
                .put("message", message);
            bw.write(response.toString());
            bw.write("\n");
            bw.flush();
        }
        
        private void sendOk(String message) throws IOException {
            JSONObject response = new JSONObject()
                .put("type", "ok")
                .put("message", message);
            bw.write(response.toString());
            bw.write("\n");
            bw.flush();
        }
        
        private void handleHeartbeat(JSONObject jo) {
            String id = jo.optString("agentId", agentId);
            AgentInfo info = agents.computeIfAbsent(id,
                k -> new AgentInfo(k, socket.getRemoteSocketAddress().toString(), Instant.now()));
            info.lastSeen = Instant.now();
            info.os = jo.optString("os", info.os);
            info.ip = socket.getRemoteSocketAddress().toString();
        }
        
        private void handleFileEvent(JSONObject jo) {
            String id = jo.optString("agentId", agentId);
            String event = jo.optString("event", "");
            String path = jo.optString("path", "");
            
            AgentInfo info = agents.computeIfAbsent(id,
                k -> new AgentInfo(k, socket.getRemoteSocketAddress().toString(), Instant.now()));
            info.lastSeen = Instant.now();
            info.lastEvent = event + ":" + path;
        }
        
        private void handleStats(JSONObject jo) {
            String id = jo.optString("agentId", agentId);
            AgentInfo info = agents.computeIfAbsent(id,
                k -> new AgentInfo(k, socket.getRemoteSocketAddress().toString(), Instant.now()));
            info.lastSeen = Instant.now();
            info.totalMods = jo.optLong("mods", info.totalMods);
            info.totalDeletes = jo.optLong("deletes", info.totalDeletes);
            info.alerts = jo.optLong("alerts", info.alerts);
        }
        
        private void handleAlert(JSONObject jo) {
            String id = jo.optString("agentId", agentId);
            String alertType = jo.optString("alertType", "unknown");
            int count = jo.optInt("count", 0);
            
            AgentInfo info = agents.computeIfAbsent(id,
                k -> new AgentInfo(k, socket.getRemoteSocketAddress().toString(), Instant.now()));
            info.lastSeen = Instant.now();
            info.lastAlert = alertType + ":" + count;
            
            LOGGER.warning("🚨 CRITICAL ALERT from " + id + ": " + alertType + " (" + count + " files)");
            
            // TRIGGER COORDINATED EMERGENCY RESPONSE ACROSS ALL MACHINES
            broadcastEmergencyResponse(id, alertType, count);
        }
        
        private void handleEmergencyAck(JSONObject jo) {
            String id = jo.optString("agentId", agentId);
            String originAgent = jo.optString("originAgent", "unknown");
            LOGGER.info("✅ Emergency response acknowledgment received from " + id + " (origin: " + originAgent + ")");
        }
    }
    
    public static class AgentInfo {
        public final String id;
        public volatile String ip;
        public volatile String os;
        public volatile Instant lastSeen;
        public volatile String lastEvent = "";
        public volatile String lastAlert = "";
        public volatile long totalMods = 0;
        public volatile long totalDeletes = 0;
        public volatile long alerts = 0;
        
        public AgentInfo(String id, String ip, Instant lastSeen) {
            this.id = id;
            this.ip = ip;
            this.lastSeen = lastSeen;
            this.os = System.getProperty("os.name");
        }
    }
    
    public static void main(String[] args) throws Exception {
        AdminServer server = new AdminServer(5555, "CHANGE_THIS_SECRET");
        server.start();
        System.out.println("🚨 Enhanced Multi-Machine Admin Server running on port 5555");
        System.out.println("Features: Coordinated Emergency Response, Multi-Agent Management");
        System.out.println("Press Ctrl+C to stop");
        
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                System.out.println("Shutting down server...");
                server.stop();
            } catch (IOException e) {
                System.err.println("Error during shutdown: " + e.getMessage());
            }
        }));
        
        Thread.currentThread().join();
    }
}
