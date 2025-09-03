package com.defender.admin;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import java.time.format.DateTimeFormatter;

/**
 * Simple row model for JavaFX table.
 */
public class AgentRow {
    private final StringProperty id = new SimpleStringProperty();
    private final StringProperty ip = new SimpleStringProperty();
    private final StringProperty os = new SimpleStringProperty();
    private final StringProperty lastSeen = new SimpleStringProperty();
    private final StringProperty lastEvent = new SimpleStringProperty();

    public AgentRow(AdminServer.AgentInfo ai) {
        id.set(ai.id);
        ip.set(ai.ip);
        os.set(ai.os == null ? System.getProperty("os.name") : ai.os);
        lastSeen.set(ai.lastSeen == null ? "" : DateTimeFormatter.ISO_INSTANT.format(ai.lastSeen));
        lastEvent.set(ai.lastEvent == null ? "" : ai.lastEvent);
    }

    public StringProperty idProperty() { return id; }
    public StringProperty ipProperty() { return ip; }
    public StringProperty osProperty() { return os; }
    public StringProperty lastSeenProperty() { return lastSeen; }
    public StringProperty lastEventProperty() { return lastEvent; }
}
