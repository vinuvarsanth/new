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
 * AgentClient: runs on endpoints and reports events to AdminServer.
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

    public AgentClient(String serverHost, int serverPort, String token, String agentId) {
        this.serverHost = serverHost;
        this.serverPort = serverPort;
        this.token = token;
        this.agentId = agentId == null ? UUID.randomUUID().toString() : agentId;
        
        // Initialize components with correct constructors
        detectionEngine = new DetectionEngine(this);
        fileMonitor = new FileMonitor(detectionEngine, this);
        emergencyResponse = new EmergencyResponse(this);
    }

    public void start(Path pathToMonitor) throws Exception {
        connectAndAuth();
        fileMonitor.startMonitoring(pathToMonitor);
        
        // Start heartbeat timer
        startHeartbeat();
        
        // Start reconnection monitor
        startReconnectionMonitor();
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
                    LOGGER.info("Successfully authenticated with admin server");
                } else {
                    throw new IOException("Authentication failed: " + resp.optString("message"));
                }
            }
        } catch (IOException e) {
            connected.set(false);
            throw e;
        }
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
        }, 5000, 5000);
    }

    private void startReconnectionMonitor() {
        Thread reconnectThread = new Thread(() -> {
            while (shouldReconnect.get()) {
                if (!connected.get()) {
                    try {
                        LOGGER.info("Attempting to reconnect to admin server...");
                        Thread.sleep(10000); // Wait 10 seconds before retry
                        connectAndAuth();
                    } catch (Exception e) {
                        LOGGER.log(Level.WARNING, "Reconnection failed: " + e.getMessage(), e);
                    }
                }
                try {
                    Thread.sleep(5000); // Check every 5 seconds
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }, "ReconnectionMonitor");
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

    // FileMonitor callback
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

    // DetectionEngine callback
    @Override
    public void onRansomwareDetected(String type, int fileCount, long timeWindowSeconds) {
        JSONObject jo = new JSONObject();
        jo.put("type", "alert");
        jo.put("agentId", agentId);
        jo.put("alertType", type);
        jo.put("count", fileCount);
        jo.put("timeWindow", timeWindowSeconds);
        sendJson(jo);
        
        // Execute local emergency response
        emergencyResponse.executeEmergencyResponse();
    }

    @Override
    public void onStatisticsUpdate(long totalMods, long totalDeletes, long alerts) {
        // Statistics are sent via heartbeat, no immediate action needed
    }

    // EmergencyResponse callbacks
    @Override
    public void onEmergencyStarted() {
        LOGGER.severe("Emergency response started");
    }

    @Override
    public void onNetworkDisconnected(boolean success) {
        LOGGER.info("Network disconnected: " + success);
    }

    @Override
    public void onSystemShutdownInitiated() {
        LOGGER.severe("System shutdown initiated");
    }

    @Override
    public void onEmergencyComplete() {
        LOGGER.info("Emergency response complete");
    }

    @Override
    public void onEmergencyError(Exception e) {
        LOGGER.log(Level.SEVERE, "Emergency response error", e);
    }

    public void shutdown() {
        shouldReconnect.set(false);
        connected.set(false);
        
        if (heartbeatTimer != null) {
            heartbeatTimer.cancel();
        }
        
        if (fileMonitor != null) {
            fileMonitor.shutdown();
        }
        
        closeConnection();
    }

    // Quick run
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 5555;
        String token = args.length > 2 ? args[2] : "CHANGE_THIS_SECRET";
        String path = args.length > 3 ? args[3] : System.getProperty("user.home");
        
        AgentClient agent = new AgentClient(host, port, token, null);
        
        // Add shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(agent::shutdown));
        
        agent.start(java.nio.file.Paths.get(path));
        Thread.currentThread().join();
    }
}
