package com.defender.admin;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.collections.*;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import java.util.concurrent.*;

/**
 * Simple Admin GUI that starts AdminServer and displays connected agents.
 */
public class AdminGUI extends Application {
    private AdminServer server;
    private ObservableList<AgentRow> rows = FXCollections.observableArrayList();
    private TableView<AgentRow> table;
    private ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    @Override
    public void start(Stage primaryStage) throws Exception {
        server = new AdminServer(5555, "CHANGE_THIS_SECRET");
        server.start();

        BorderPane root = new BorderPane();
        root.setPadding(new Insets(10));
        table = new TableView<>(rows);
        TableColumn<AgentRow, String> idCol = new TableColumn<>("Agent ID"); idCol.setCellValueFactory(p -> p.getValue().idProperty());
        TableColumn<AgentRow, String> ipCol = new TableColumn<>("IP"); ipCol.setCellValueFactory(p -> p.getValue().ipProperty());
        TableColumn<AgentRow, String> osCol = new TableColumn<>("OS"); osCol.setCellValueFactory(p -> p.getValue().osProperty());
        TableColumn<AgentRow, String> seenCol = new TableColumn<>("Last Seen"); seenCol.setCellValueFactory(p -> p.getValue().lastSeenProperty());
        TableColumn<AgentRow, String> lastEventCol = new TableColumn<>("Last Event"); lastEventCol.setCellValueFactory(p -> p.getValue().lastEventProperty());
        table.getColumns().addAll(idCol, ipCol, osCol, seenCol, lastEventCol);
        root.setCenter(table);

        Scene scene = new Scene(root, 900, 500);
        primaryStage.setScene(scene);
        primaryStage.setTitle("Admin Dashboard - Ransomware Defender");
        primaryStage.show();

        scheduler.scheduleAtFixedRate(this::refreshTable, 0, 2, TimeUnit.SECONDS);
    }

    private void refreshTable() {
        var agentInfos = server.listAgents();
        Platform.runLater(() -> {
            rows.clear();
            for (var ai : agentInfos) rows.add(new AgentRow(ai));
        });
    }

    @Override
    public void stop() throws Exception {
        scheduler.shutdownNow();
        server.stop();
        super.stop();
    }
}
