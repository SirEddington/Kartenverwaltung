package de.eltviller_carneval_verein.karten.model;

public enum PaymentStatus {
    NONE("Offen", false),
    CASH("Bar", true),
    CARD("Karte", true),
    TRANSFER("Überweisung", true);

    private final String displayName;
    private final boolean method;

    PaymentStatus(String displayName, boolean method) {
        this.displayName = displayName;
        this.method = method;
    }

    public String getDisplayName() {
        return displayName;
    }

    /** Ob der Wert eine Zahlungsart ist, mit der sich bezahlen lässt; {@link #NONE} ist keine. */
    public boolean isMethod() {
        return method;
    }
}
