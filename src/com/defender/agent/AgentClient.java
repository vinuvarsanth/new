package com.defender.agent;

import com.defender.DetectionEngine;
import com.defender.FileMonitor;
import com.defender.EmergencyResponse;
import java.io.*;
import java.net.Socket;
import java.nio.file.Path;
import java.nio.file.WatchEvent;
import java.time.Instant;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.logging.Level;
import org.json.JSONObject;

/**
 * Enhanced AgentClient with coordinated emergency response capabilities
 */
public class AgentClient implements FileMonitor.FileMonitorCallback, DetectionEngine.DetectionCallback, EmergencyResponse.EmergencyCallback {
    private static final Logger LOGGER = Logger.getLogger(AgentClient.class.getName());
    
    private final String serverHost;
    private final int serverPort;
    private final String token;
    private final String agentId;
    
    private Socket socket;
    private BufferedWriter out;
    private BufferedReader in;
    private FileMonitor fileMonitor;
    private DetectionEngine detectionEngine;
    private EmergencyResponse emergencyResponse;
    private Timer heartbeatTimer;
    private AtomicBoolean connected = new AtomicBoolean(false);
    private AtomicBoolean shouldReconnect = new AtomicBoolean(true);
    private Thread commandListener;
    
    public AgentClient(String serverHost, int serverPort, String token, String agentId) {
        this.serverHost = serverHost;
        this.serverPort = serverPort;
        this.token = token;
        this.agentId = agentId == null ? UUID.randomUUID().toString() : agentId;
        
        detectionEngine = new DetectionEngine(this);
        fileMonitor = new FileMonitor(detectionEngine, this);
        emergencyResponse = new EmergencyResponse(this);
        
        LOGGER.info("Enhanced AgentClient initialized: " + this.agentId);
    }
    
    public void start(Path pathToMonitor) throws Exception {
        LOGGER.info("Starting enhanced agent client...");
        connectAndAuth();
        fileMonitor.startMonitoring(pathToMonitor);
        
        // Start command listener
        startCommandListener();
        
        // Start heartbeat timer
        startHeartbeat();
        
        // Start reconnection monitor
        startReconnectionMonitor();
        
        LOGGER.info("Agent client fully started and monitoring: " + pathToMonitor);
    }
    
    private void connectAndAuth() throws IOException {
        try {
            socket = new Socket(serverHost, serverPort);
            out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream()));
            in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            
            JSONObject auth = new JSONObject();
            auth.put("type", "auth");
            auth.put("token", token);
            auth.put("agentId", agentId);
            auth.put("os", System.getProperty("os.name"));
            
            sendJson(auth);
            
            // Wait for auth response
            String response = in.readLine();
            if (response != null) {
                JSONObject resp = new JSONObject(response);
                if ("ok".equals(resp.optString("type"))) {
                    connected.set(true);
                    LOGGER.info("✅ Successfully authenticated with admin server");
                } else {
                    throw new IOException("Authentication failed: " + resp.optString("message"));
                }
            }
        } catch (IOException e) {
            connected.set(false);
            throw e;
        }
    }
    
    /**
     * Listen for commands from admin server
     */
    private void startCommandListener() {
        commandListener = new Thread(() -> {
            while (connected.get() && shouldReconnect.get()) {
                try {
                    String command = in.readLine();
                    if (command != null) {
                        processCommand(command);
                    }
                } catch (IOException e) {
                    if (connected.get()) {
                        LOGGER.warning("Lost connection to admin server: " + e.getMessage());
                        connected.set(false);
                        closeConnection();
                    }
                    break;
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "Error processing command", e);
                }
            }
        }, "CommandListener-" + agentId);
        commandListener.setDaemon(true);
        commandListener.start();
    }
    
    /**
     * Process commands received from admin server
     */
    private void processCommand(String commandStr) {
        try {
            JSONObject command = new JSONObject(commandStr);
            String type = command.optString("type", "");
            
            LOGGER.info("Processing command: " + type);
            
            switch (type) {
                case "emergency_response":
                    handleEmergencyCommand(command);
                    break;
                case "shutdown":
                    handleShutdownCommand(command);
                    break;
                case "reset_stats":
                    detectionEngine.resetStatistics();
                    LOGGER.info("Statistics reset by admin command");
                    break;
                case "test_emergency":
                    LOGGER.info("Test emergency command received");
                    emergencyResponse.executeEmergencyResponse();
                    break;
                default:
                    LOGGER.info("Unknown command received: " + type);
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to process command: " + commandStr, e);
        }
    }
    
    /**
     * Handle emergency response command from admin server
     */
    private void handleEmergencyCommand(JSONObject command) {
        String cmd = command.optString("command", "");
        String originAgent = command.optString("originAgent", "unknown");
        String alertType = command.optString("alertType", "unknown");
        int fileCount = command.optInt("fileCount", 0);
        
        if ("execute_emergency".equals(cmd)) {
            LOGGER.severe("🚨🚨🚨 EMERGENCY COMMAND RECEIVED FROM ADMIN SERVER 🚨🚨🚨");
            LOGGER.severe("Origin Agent: " + originAgent);
            LOGGER.severe("Alert Type: " + alertType);
            LOGGER.severe("File Count: " + fileCount);
            LOGGER.severe("EXECUTING COORDINATED EMERGENCY RESPONSE NOW!");
            
            // Execute emergency response immediately
            emergencyResponse.executeEmergencyResponse();
            
            // Send acknowledgment
            JSONObject ack = new JSONObject();
            ack.put("type", "emergency_ack");
            ack.put("agentId", agentId);
            ack.put("originAgent", originAgent);
            ack.put("timestamp", Instant.now().toEpochMilli());
            sendJson(ack);
            
            LOGGER.severe("Emergency acknowledgment sent to admin server");
        }
    }
    
    /**
     * Handle shutdown command from admin server
     */
    private void handleShutdownCommand(JSONObject command) {
        LOGGER.warning("Shutdown command received from admin server");
        shutdown();
    }
    
    private void startHeartbeat() {
        heartbeatTimer = new Timer(true);
        heartbeatTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                if (connected.get()) {
                    sendHeartbeat();
                    sendStats();
                }
            }
        }, 2000, 2000); // Reduced interval for better responsiveness
    }
    
    private void startReconnectionMonitor() {
        Thread reconnectThread = new Thread(() -> {
            while (shouldReconnect.get()) {
                if (!connected.get()) {
                    try {
                        LOGGER.info("Attempting to reconnect to admin server...");
                        Thread.sleep(3000); // Reduced wait time
                        connectAndAuth();
                        startCommandListener(); // Restart command listener
                    } catch (Exception e) {
                        LOGGER.log(Level.WARNING, "Reconnection failed: " + e.getMessage(), e);
                    }
                }
                
                try {
                    Thread.sleep(1000); // Check more frequently
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "ReconnectionMonitor-" + agentId);
        reconnectThread.setDaemon(true);
        reconnectThread.start();
    }
    
    private synchronized void sendJson(JSONObject jo) {
        if (!connected.get() || out == null) {
            return;
        }
        
        try {
            out.write(jo.toString());
            out.write("\n");
            out.flush();
        } catch (IOException e) {
            LOGGER.warning("Failed to send to admin: " + e.getMessage());
            connected.set(false);
            closeConnection();
        }
    }
    
    private void closeConnection() {
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Error closing connection", e);
        }
        
        socket = null;
        out = null;
        in = null;
    }
    
    private void sendHeartbeat() {
        JSONObject jo = new JSONObject();
        jo.put("type", "heartbeat");
        jo.put("agentId", agentId);
        jo.put("timestamp", Instant.now().toEpochMilli());
        jo.put("os", System.getProperty("os.name"));
        sendJson(jo);
    }
    
    private void sendStats() {
        JSONObject jo = new JSONObject();
        jo.put("type", "stats");
        jo.put("agentId", agentId);
        jo.put("mods", detectionEngine.getTotalModifications());
        jo.put("deletes", detectionEngine.getTotalDeletions());
        jo.put("alerts", detectionEngine.getAlertsTriggered());
        sendJson(jo);
    }
    
    // FileMonitor callback methods
    @Override
    public void onFileEvent(WatchEvent.Kind<?> kind, Path path) {
        JSONObject jo = new JSONObject();
        jo.put("type", "file_event");
        jo.put("agentId", agentId);
        jo.put("event", kind.name());
        jo.put("path", path.toString());
        jo.put("timestamp", Instant.now().toEpochMilli());
        sendJson(jo);
    }
    
    @Override
    public void onMonitoringStarted(Path path) {
        LOGGER.info("Monitoring started: " + path);
    }
    
    @Override
    public void onMonitoringStopped() {
        LOGGER.info("Monitoring stopped");
    }
    
    @Override
    public void onError(Exception e) {
        LOGGER.log(Level.SEVERE, "Monitor error: " + e.getMessage(), e);
    }
    
    // DetectionEngine callback methods
    @Override
    public void onRansomwareDetected(String type, int fileCount, long timeWindowSeconds) {
        LOGGER.severe("🚨 LOCAL RANSOMWARE DETECTION - Type: " + type + ", Files: " + fileCount);
        
        // Send alert to admin server
        JSONObject jo = new JSONObject();
        jo.put("type", "alert");
        jo.put("agentId", agentId);
        jo.put("alertType", type);
        jo.put("count", fileCount);
        jo.put("timeWindow", timeWindowSeconds);
        sendJson(jo);
        
        LOGGER.severe("Alert sent to admin server - executing local emergency response");
        
        // Execute local emergency response
        emergencyResponse.executeEmergencyResponse();
    }
    
    @Override
    public void onStatisticsUpdate(long totalMods, long totalDeletes, long alerts) {
        // Statistics are sent via heartbeat, no immediate action needed
    }
    
    // EmergencyResponse callback methods
    @Override
    public void onEmergencyStarted() {
        LOGGER.severe("🚨 Emergency response started on agent: " + agentId);
        
        // Notify admin server about emergency start
        JSONObject jo = new JSONObject();
        jo.put("type", "emergency_status");
        jo.put("agentId", agentId);
        jo.put("status", "started");
        jo.put("timestamp", Instant.now().toEpochMilli());
        sendJson(jo);
    }
    
    @Override
    public void onNetworkDisconnected(boolean success) {
        LOGGER.info("Network disconnected: " + success + " on agent: " + agentId);
        
        if (success) {
            LOGGER.info("✅ Network successfully isolated on agent: " + agentId);
        } else {
            LOGGER.warning("❌ Network isolation failed on agent: " + agentId);
        }
        
        // Try to send status if still connected (before network disconnect)
        try {
            JSONObject jo = new JSONObject();
            jo.put("type", "emergency_status");
            jo.put("agentId", agentId);
            jo.put("status", "network_disconnected");
            jo.put("success", success);
            jo.put("timestamp", Instant.now().toEpochMilli());
            sendJson(jo);
        } catch (Exception e) {
            // Expected if network was actually disconnected
            LOGGER.info("Could not send network status (expected if network disconnected)");
        }
    }
    
    @Override
    public void onSystemShutdownInitiated() {
        LOGGER.severe("💀 System shutdown initiated on agent: " + agentId);
        
        // Last attempt to notify admin server
        try {
            JSONObject jo = new JSONObject();
            jo.put("type", "emergency_status");
            jo.put("agentId", agentId);
            jo.put("status", "shutdown_initiated");
            jo.put("timestamp", Instant.now().toEpochMilli());
            sendJson(jo);
            
            // Force flush
            if (out != null) {
                out.flush();
            }
        } catch (Exception e) {
            LOGGER.warning("Could not send shutdown status: " + e.getMessage());
        }
    }
    
    @Override
    public void onEmergencyComplete() {
        LOGGER.info("✅ Emergency response complete on agent: " + agentId);
        
        JSONObject jo = new JSONObject();
        jo.put("type", "emergency_status");
        jo.put("agentId", agentId);
        jo.put("status", "complete");
        jo.put("timestamp", Instant.now().toEpochMilli());
        sendJson(jo);
    }
    
    @Override
    public void onEmergencyError(Exception e) {
        LOGGER.log(Level.SEVERE, "❌ Emergency response error on agent: " + agentId, e);
        
        JSONObject jo = new JSONObject();
        jo.put("type", "emergency_status");
        jo.put("agentId", agentId);
        jo.put("status", "error");
        jo.put("error", e.getMessage());
        jo.put("timestamp", Instant.now().toEpochMilli());
        sendJson(jo);
    }
    
    /**
     * Get connection status
     */
    public boolean isConnected() {
        return connected.get();
    }
    
    /**
     * Get agent ID
     */
    public String getAgentId() {
        return agentId;
    }
    
    /**
     * Get detection engine statistics
     */
    public String getStatistics() {
        return String.format("Agent %s - Mods: %d, Deletes: %d, Alerts: %d", 
            agentId, 
            detectionEngine.getTotalModifications(),
            detectionEngine.getTotalDeletions(),
            detectionEngine.getAlertsTriggered());
    }
    
    /**
     * Force send statistics update
     */
    public void forceStatsUpdate() {
        if (connected.get()) {
            sendStats();
        }
    }
    
    /**
     * Test emergency response manually
     */
    public void testEmergencyResponse() {
        LOGGER.info("Manual emergency response test initiated on agent: " + agentId);
        emergencyResponse.executeEmergencyResponse();
    }
    
    /**
     * Reset detection statistics
     */
    public void resetStats() {
        detectionEngine.resetStatistics();
        LOGGER.info("Statistics reset on agent: " + agentId);
    }
    
    /**
     * Shutdown the agent client
     */
    public void shutdown() {
        LOGGER.info("Shutting down agent: " + agentId);
        
        shouldReconnect.set(false);
        connected.set(false);
        
        // Cancel heartbeat timer
        if (heartbeatTimer != null) {
            heartbeatTimer.cancel();
            heartbeatTimer = null;
        }
        
        // Interrupt command listener thread
        if (commandListener != null && commandListener.isAlive()) {
            commandListener.interrupt();
        }
        
        // Stop file monitoring
        if (fileMonitor != null) {
            fileMonitor.shutdown();
        }
        
        // Send shutdown notification
        try {
            JSONObject jo = new JSONObject();
            jo.put("type", "agent_shutdown");
            jo.put("agentId", agentId);
            jo.put("timestamp", Instant.now().toEpochMilli());
            sendJson(jo);
        } catch (Exception e) {
            LOGGER.warning("Could not send shutdown notification: " + e.getMessage());
        }
        
        // Close connection
        closeConnection();
        
        LOGGER.info("Agent shutdown complete: " + agentId);
    }
    
    /**
     * Main method for standalone agent execution
     */
    public static void main(String[] args) throws Exception {
        System.out.println("🚨 Enhanced Ransomware Defender Agent Client");
        System.out.println("Features: Multi-Machine Coordination, Emergency Response");
        System.out.println("========================================");
        
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 5555;
        String token = args.length > 2 ? args[2] : "CHANGE_THIS_SECRET";
        String path = args.length > 3 ? args[3] : System.getProperty("user.home");
        
        System.out.println("Server: " + host + ":" + port);
        System.out.println("Monitor Path: " + path);
        System.out.println("Starting agent...");
        
        AgentClient agent = new AgentClient(host, port, token, null);
        
        // Add shutdown hook for clean shutdown
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down agent...");
            agent.shutdown();
            System.out.println("Agent shutdown complete.");
        }));
        
        try {
            agent.start(java.nio.file.Paths.get(path));
            System.out.println("✅ Agent started successfully!");
            System.out.println("Agent ID: " + agent.getAgentId());
            System.out.println("Press Ctrl+C to stop");
            
            // Keep main thread alive
            Thread.currentThread().join();
            
        } catch (Exception e) {
            System.err.println("❌ Failed to start agent: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
