package de.eltviller_carneval_verein.karten.ui.input;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import javafx.util.StringConverter;

/**
 * Umhüllt einen Converter, der bei unlesbarem Text eine Exception wirft: {@link #fromString} wirft nie, sondern
 * merkt sich den Fehler und gibt einen Ersatzwert zurück (den bisherigen Wert der Zelle oder des Spinners). Wer den
 * Converter benutzt, fragt danach mit {@link #takeFailure()}, ob die Eingabe gelesen werden konnte. Der Merker hängt
 * am Converter und nicht am Auslöser (Enter oder Fokusverlust), deshalb ist er unabhängig davon, wie JavaFX das
 * Bestätigen anstößt.
 *
 * @param <T> Typ des gelesenen Werts
 */
public final class ParsingConverter<T> extends StringConverter<T> {

	/** Ein nicht lesbarer oder nicht erlaubter Text und die Fehlerart, die dazu gehört. */
	public record Failure(InputIssue issue, String text) {
	}

	private final StringConverter<T> delegate;
	private final InputIssue issueOnFailure;
	private final Supplier<T> fallback;
	private final Function<T, InputIssue> rejection;
	private Failure failure;

	/**
	 * @param delegate       der eigentliche Converter, darf bei unlesbarem Text eine {@link RuntimeException} werfen
	 * @param issueOnFailure Fehlerart, die bei einer Exception gemerkt wird
	 * @param fallback       liefert den Wert, der bei einem Fehler zurückgegeben wird
	 */
	public ParsingConverter(StringConverter<T> delegate, InputIssue issueOnFailure, Supplier<T> fallback) {
		this(delegate, issueOnFailure, fallback, null);
	}

	/**
	 * @param rejection die Fehlerart eines lesbaren, aber hier nicht erlaubten Werts (etwa ein Betrag 0), sonst
	 *                  {@code null}; er wird behandelt wie ein unlesbarer Text. Der bisherige Wert ({@code fallback}) wird nie
	 *                  abgelehnt: Ihn unverändert zu bestätigen, ist keine Eingabe. {@code null}: jeder lesbare Wert gilt
	 */
	public ParsingConverter(StringConverter<T> delegate, InputIssue issueOnFailure, Supplier<T> fallback, Function<T, InputIssue> rejection) {
		this.delegate = delegate;
		this.issueOnFailure = issueOnFailure;
		this.fallback = fallback;
		this.rejection = rejection;
	}

	@Override
	public String toString(T value) {
		return delegate.toString(value);
	}

	@Override
	public T fromString(String text) {
		T value;
		try {
			value = delegate.fromString(text);
		} catch (RuntimeException e) {
			return failed(issueOnFailure, text);
		}
		InputIssue rejected = rejection == null || CellValues.isUnchanged(fallback.get(), value) ? null : rejection.apply(value);
		if (rejected != null) {
			return failed(rejected, text);
		}
		failure = null;
		return value;
	}

	private T failed(InputIssue issue, String text) {
		failure = new Failure(issue, text == null ? "" : text);
		return fallback.get();
	}

	/** Der Fehler des letzten {@link #fromString}-Aufrufs, falls es einen gab; ein zweiter Aufruf liefert nichts. */
	public Optional<Failure> takeFailure() {
		Optional<Failure> taken = Optional.ofNullable(failure);
		failure = null;
		return taken;
	}
}
