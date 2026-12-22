package de.eltviller_carneval_verein.karten.ui.event;

import de.eltviller_carneval_verein.karten.model.Booking;
import de.eltviller_carneval_verein.karten.ui.sales.PaymentCell;
import javafx.scene.control.Tooltip;
import javafx.scene.control.cell.ComboBoxTableCell;

/**
 * Die Zelle "Zahlungsart" der Sitz-Tabelle (KARV-199): eine Auswahlliste, deren Einträge der Buchung der Zeile folgen
 * ({@link PaymentCell#choices}). Die Kartentabelle hat dafür {@code TicketCells.comboBox}.
 */
final class PaymentMethodCell extends ComboBoxTableCell<Booking, String> {

	/** Die Buchung über den Index der Zelle: Die Zeile führt ihren Wert beim Neuzeichnen erst nach den Zellen nach. */
	private Booking booking() {
		int index = getIndex();
		return getTableView() == null || index < 0 || index >= getTableView().getItems().size() ? null : getTableView().getItems().get(index);
	}

	@Override
	public void startEdit() {
		Booking booking = booking();
		if (booking != null) {
			// vor super: Dort übernimmt die Liste den angezeigten Text als Wert, auch wenn er nicht zur Wahl steht
			getItems().setAll(PaymentCell.choiceTexts(booking));
		}
		super.startEdit();
	}

	@Override
	public void updateItem(String item, boolean empty) {
		super.updateItem(item, empty);
		Booking booking = empty ? null : booking();
		String tooltip = booking == null ? null : PaymentCell.tooltip(booking);
		setTooltip(tooltip == null ? null : new Tooltip(tooltip));
	}
}
