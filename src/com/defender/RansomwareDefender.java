package com.defender;

import java.util.logging.Level;
import java.util.logging.Logger;
import java.nio.file.Paths;
import com.defender.gui.DefenderGUI;
import com.defender.admin.AdminGUI;
import com.defender.admin.AdminServer;
import com.defender.agent.AgentClient;
import javafx.application.Application;

/**
 * Main class for Ransomware Defender Application
 * Supports multiple launch modes via command line arguments
 */
public class RansomwareDefender {
    private static final Logger LOGGER = Logger.getLogger(RansomwareDefender.class.getName());

    public static void main(String[] args) {
        try {
            // Print arguments for debugging
            LOGGER.info("Arguments received: " + java.util.Arrays.toString(args));
            
            if (args.length == 0) {
                // Default: Launch standalone GUI
                LOGGER.info("Launching Ransomware Defender GUI (Standalone Mode)...");
                Application.launch(DefenderGUI.class, args);
                
            } else if ("--admin".equals(args[0])) {
                // Launch Admin GUI
                LOGGER.info("Launching Admin Dashboard GUI...");
                Application.launch(AdminGUI.class, args);
                
            } else if ("--admin-server".equals(args[0])) {
                // Launch Admin Server (console only)
                LOGGER.info("Launching Admin Server (Console Mode)...");
                int port = args.length > 1 ? Integer.parseInt(args[1]) : 5555;
                String token = args.length > 2 ? args[2] : "SECRET";
                
                AdminServer server = new AdminServer(port, token);
                
                // Add shutdown hook
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        System.out.println("Shutting down admin server...");
                        server.stop();
                    } catch (Exception e) {
                        System.err.println("Error during shutdown: " + e.getMessage());
                    }
                }));
                
                server.start();
                System.out.println("Admin Server running on port " + port);
                System.out.println("Press Ctrl+C to stop");
                Thread.currentThread().join();
                
            } else if ("--agent".equals(args[0])) {
                // Launch Agent Client (console only)
                if (args.length < 5) {
                    System.err.println("Usage: --agent <server_ip> <port> <token> <watch_path>");
                    System.err.println("Example: --agent 127.0.0.1 5555 SECRET \"C:\\Users\\username\\Documents\"");
                    System.exit(1);
                }
                
                String serverIp = args[1];
                int port = Integer.parseInt(args[2]);
                String token = args[3];
                String watchPath = args[4];
                
                LOGGER.info("Launching Agent Client (Console Mode)...");
                System.out.println("Connecting to: " + serverIp + ":" + port);
                System.out.println("Monitoring: " + watchPath);
                
                AgentClient agent = new AgentClient(serverIp, port, token, null);
                
                // Add shutdown hook
                Runtime.getRuntime().addShutdownHook(new Thread(agent::shutdown));
                
                agent.start(Paths.get(watchPath));
                System.out.println("Agent started successfully. Press Ctrl+C to stop");
                Thread.currentThread().join();
                
            } else {
                System.err.println("Unknown argument: " + args[0]);
                System.err.println("Usage:");
                System.err.println("  (no args)                              - Launch standalone GUI");
                System.err.println("  --admin                                - Launch admin dashboard GUI");
                System.err.println("  --admin-server [port] [token]          - Launch admin server (console)");
                System.err.println("  --agent <ip> <port> <token> <path>     - Launch agent client (console)");
                System.exit(1);
            }
            
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to start application", e);
            e.printStackTrace();
            System.exit(1);
        }
    }
}
