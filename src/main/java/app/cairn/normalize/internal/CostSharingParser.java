package app.cairn.normalize.internal;

import app.cairn.common.Money;
import app.cairn.normalize.internal.ParsedCostRule.Coinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Copay;
import app.cairn.normalize.internal.ParsedCostRule.CopayPlusCoinsurance;
import app.cairn.normalize.internal.ParsedCostRule.Free;
import app.cairn.normalize.internal.ParsedCostRule.NotCovered;
import app.cairn.normalize.internal.ParsedCostRule.Unparsed;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Parses the text of one SBC cost-sharing cell into a typed rule (design section 3). A single-pass
 * tokenizer feeds a small fixed grammar; there is no regex, so no input can cause backtracking
 * (TM-16). Text the grammar does not know becomes {@link Unparsed} with a reason, never a guess.
 */
final class CostSharingParser {

  static final int MAX_LENGTH = 500;

  private static final int MAX_AMOUNT_DIGITS = 10;
  private static final int MAX_CENTS_DIGITS = 2;
  private static final int MAX_RATE_INTEGER_DIGITS = 3;
  private static final int MAX_RATE_DECIMALS = 2;
  private static final int RATE_SCALE = 4;
  private static final int GROUP_DIGITS = 3;
  private static final Set<String> UNITS =
      Set.of("visit", "stay", "admission", "prescription", "day");

  private CostSharingParser() {}

  /**
   * Returns the typed rule for the cell, or {@link Unparsed} with a reason.
   *
   * @param copaysExemptFromDeductible true when the plan says the deductible does not apply to
   *     copayments; it changes only a bare copay
   * @throws NullPointerException if the text is null
   */
  static ParsedCostRule parse(String cellText, boolean copaysExemptFromDeductible) {
    Objects.requireNonNull(cellText, "cellText must not be null");
    if (cellText.length() > MAX_LENGTH) {
      return unknown();
    }
    List<Token> tokens = tokenize(cellText);
    if (tokens.isEmpty()) {
      return unknown();
    }
    return parseForm(tokens, tokens.size(), copaysExemptFromDeductible)
        .orElseGet(() -> new Unparsed(reasonFor(tokens)));
  }

  private static Unparsed unknown() {
    return new Unparsed(UnparsedReason.UNKNOWN_PHRASE);
  }

  // ---- Reasons ----

  // Precedence from the card: minimum and maximum, extra condition, setting split, unknown. A
  // malformed number, or a second amount or rate (which a single form never has), rules out the
  // more specific reasons, so such cells are unknown phrases (criterion 5).
  private static UnparsedReason reasonFor(List<Token> tokens) {
    if (tokens.stream().anyMatch(t -> t.kind() == Kind.MALFORMED)) {
      return UnparsedReason.UNKNOWN_PHRASE;
    }
    if (hasWord(tokens, "minimum") && hasWord(tokens, "maximum")) {
      return UnparsedReason.MINIMUM_MAXIMUM;
    }
    if (!repeatsARole(tokens) && hasExtraCondition(tokens)) {
      return UnparsedReason.EXTRA_CONDITION;
    }
    if (hasSettingMarker(tokens)) {
      return UnparsedReason.SETTING_SPLIT;
    }
    return UnparsedReason.UNKNOWN_PHRASE;
  }

  private static boolean hasWord(List<Token> tokens, String word) {
    return tokens.stream().anyMatch(t -> t.isWord(word));
  }

  private static boolean repeatsARole(List<Token> tokens) {
    return count(tokens, Kind.AMOUNT) > 1 || count(tokens, Kind.RATE) > 1;
  }

  private static long count(List<Token> tokens, Kind kind) {
    return tokens.stream().filter(t -> t.kind() == kind).count();
  }

  // A recognized form, then a ";" clause or a "for" qualifier with more text after it.
  private static boolean hasExtraCondition(List<Token> tokens) {
    for (int i = 1; i < tokens.size() - 1; i++) {
      Token token = tokens.get(i);
      boolean boundary = token.isSymbol(";") || token.isWord("for");
      if (boundary && parseForm(tokens, i, false).isPresent()) {
        return true;
      }
    }
    return false;
  }

  // A label ending in ":" ("Office:", "Hospital-based:") or a "(retail)", "(mail)" or
  // "(mail order)" marker.
  private static boolean hasSettingMarker(List<Token> tokens) {
    for (int i = 0; i < tokens.size(); i++) {
      if (tokens.get(i).kind() == Kind.WORD
          && i + 1 < tokens.size()
          && tokens.get(i + 1).isSymbol(":")) {
        return true;
      }
      if (tokens.get(i).isSymbol("(") && isMarker(tokens, i + 1)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isMarker(List<Token> tokens, int from) {
    Cursor cursor = new Cursor(tokens, tokens.size(), from);
    boolean retail = cursor.word("retail");
    boolean mail = !retail && cursor.word("mail");
    if (mail) {
      cursor.word("order");
    }
    return (retail || mail) && cursor.symbol(")");
  }

  // ---- Grammar ----

  private enum DeductibleClause {
    NONE,
    APPLIES,
    DOES_NOT_APPLY
  }

  // Parses tokens[0, end) as exactly one form.
  private static Optional<ParsedCostRule> parseForm(List<Token> tokens, int end, boolean exempt) {
    return notCovered(new Cursor(tokens, end, 0))
        .or(() -> noCharge(new Cursor(tokens, end, 0)))
        .or(() -> zeroAmount(new Cursor(tokens, end, 0)))
        .or(() -> copayFirst(new Cursor(tokens, end, 0), exempt))
        .or(() -> coinsuranceFirst(new Cursor(tokens, end, 0)));
  }

  private static Optional<ParsedCostRule> notCovered(Cursor c) {
    return c.word("not") && c.word("covered") && c.atEnd()
        ? Optional.of(new NotCovered())
        : Optional.empty();
  }

  private static Optional<ParsedCostRule> noCharge(Cursor c) {
    if (!(c.word("no") && c.word("charge"))) {
      return Optional.empty();
    }
    DeductibleClause clause = c.deductibleClause();
    return c.atEnd() ? Optional.of(new Free(clause == DeductibleClause.APPLIES)) : Optional.empty();
  }

  private static Optional<ParsedCostRule> zeroAmount(Cursor c) {
    Optional<Money> amount = c.amount();
    if (amount.isEmpty() || !amount.get().isZero()) {
      return Optional.empty();
    }
    DeductibleClause clause = c.deductibleClause();
    return c.atEnd() ? Optional.of(new Free(clause == DeductibleClause.APPLIES)) : Optional.empty();
  }

  // "$X copay[/unit]" alone, or followed by "then", "plus" or "+" and "N% coinsurance".
  private static Optional<ParsedCostRule> copayFirst(Cursor c, boolean exempt) {
    Optional<Money> copay = copayPart(c);
    if (copay.isEmpty()) {
      return Optional.empty();
    }
    if (c.word("then") || c.word("plus") || c.symbol("+")) {
      Optional<BigDecimal> rate = c.rate();
      if (rate.isEmpty() || !c.word("coinsurance")) {
        return Optional.empty();
      }
      DeductibleClause clause = c.deductibleClause();
      return c.atEnd()
          ? Optional.of(
              new CopayPlusCoinsurance(
                  copay.get(), rate.get(), clause != DeductibleClause.DOES_NOT_APPLY))
          : Optional.empty();
    }
    DeductibleClause clause = c.deductibleClause();
    if (!c.atEnd()) {
      return Optional.empty();
    }
    // Only a bare copay takes the plan-level exemption; an explicit phrase always wins.
    boolean applies =
        clause == DeductibleClause.NONE ? !exempt : clause == DeductibleClause.APPLIES;
    return Optional.of(new Copay(copay.get(), applies));
  }

  // "N% coinsurance", or "N% coinsurance after $X copay[/unit]".
  private static Optional<ParsedCostRule> coinsuranceFirst(Cursor c) {
    Optional<BigDecimal> rate = c.rate();
    if (rate.isEmpty() || !c.word("coinsurance")) {
      return Optional.empty();
    }
    int mark = c.position();
    if (c.word("after")) {
      Optional<Money> copay = copayPart(c);
      if (copay.isPresent()) {
        DeductibleClause clause = c.deductibleClause();
        return c.atEnd()
            ? Optional.of(
                new CopayPlusCoinsurance(
                    copay.get(), rate.get(), clause != DeductibleClause.DOES_NOT_APPLY))
            : Optional.empty();
      }
    }
    c.reset(mark);
    DeductibleClause clause = c.deductibleClause();
    return c.atEnd()
        ? Optional.of(new Coinsurance(rate.get(), clause != DeductibleClause.DOES_NOT_APPLY))
        : Optional.empty();
  }

  // "$X" with "copay", "/ unit" or both; a bare amount is not a copay.
  private static Optional<Money> copayPart(Cursor c) {
    Optional<Money> amount = c.amount();
    if (amount.isEmpty()) {
      return Optional.empty();
    }
    boolean copayWord = c.word("copay");
    boolean unit = false;
    if (c.symbol("/")) {
      if (!c.unit()) {
        return Optional.empty();
      }
      unit = true;
    }
    return copayWord || unit ? amount : Optional.empty();
  }

  /** A position in the token list; each form starts from a fresh cursor. */
  private static final class Cursor {
    private final List<Token> tokens;
    private final int end;
    private int position;

    Cursor(List<Token> tokens, int end, int position) {
      this.tokens = tokens;
      this.end = end;
      this.position = position;
    }

    int position() {
      return position;
    }

    void reset(int mark) {
      position = mark;
    }

    boolean atEnd() {
      return position == end;
    }

    private Optional<Token> peek() {
      return position < end ? Optional.of(tokens.get(position)) : Optional.empty();
    }

    boolean word(String word) {
      return advanceIf(peek().filter(t -> t.isWord(word)).isPresent());
    }

    boolean symbol(String symbol) {
      return advanceIf(peek().filter(t -> t.isSymbol(symbol)).isPresent());
    }

    boolean unit() {
      return advanceIf(
          peek().filter(t -> t.kind() == Kind.WORD && UNITS.contains(t.text())).isPresent());
    }

    Optional<Money> amount() {
      Optional<Money> amount = peek().filter(t -> t.kind() == Kind.AMOUNT).map(Token::amount);
      advanceIf(amount.isPresent());
      return amount;
    }

    Optional<BigDecimal> rate() {
      Optional<BigDecimal> rate = peek().filter(t -> t.kind() == Kind.RATE).map(Token::rate);
      advanceIf(rate.isPresent());
      return rate;
    }

    // "after deductible", or "; deductible does not apply" with a comma or "doesn't".
    DeductibleClause deductibleClause() {
      int mark = position;
      if (word("after") && word("deductible")) {
        return DeductibleClause.APPLIES;
      }
      position = mark;
      if ((symbol(";") || symbol(",")) && word("deductible") && doesNot() && word("apply")) {
        return DeductibleClause.DOES_NOT_APPLY;
      }
      position = mark;
      return DeductibleClause.NONE;
    }

    private boolean doesNot() {
      return word("doesn't") || (word("does") && word("not"));
    }

    private boolean advanceIf(boolean matched) {
      if (matched) {
        position++;
      }
      return matched;
    }
  }

  // ---- Tokenizer ----

  private enum Kind {
    WORD,
    AMOUNT,
    RATE,
    NUMBER,
    SYMBOL,
    MALFORMED
  }

  // Fields not used by a kind are null; tokens never leave this class.
  private record Token(Kind kind, String text, Money amount, BigDecimal rate) {

    static Token of(Kind kind, String text) {
      return new Token(kind, text, null, null);
    }

    boolean isWord(String word) {
      return kind == Kind.WORD && text.equals(word);
    }

    boolean isSymbol(String symbol) {
      return kind == Kind.SYMBOL && text.equals(symbol);
    }
  }

  // One pass over the text. Whitespace runs are dropped, words are lower-cased with Locale.ROOT,
  // and a final "." is removed.
  private static List<Token> tokenize(String text) {
    List<Token> tokens = new ArrayList<>();
    int i = 0;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (isSpace(c)) {
        i++;
      } else if (isLetter(c)) {
        i = readWord(text, i, tokens);
      } else if (c == '$' && i + 1 < text.length() && isDigit(text.charAt(i + 1))) {
        i = readAmount(text, i + 1, tokens);
      } else if (isDigit(c)) {
        i = readNumberOrRate(text, i, tokens);
      } else {
        tokens.add(Token.of(Kind.SYMBOL, String.valueOf(c)));
        i++;
      }
    }
    if (!tokens.isEmpty() && tokens.getLast().isSymbol(".")) {
      tokens.removeLast();
    }
    return tokens;
  }

  private static int readWord(String text, int start, List<Token> tokens) {
    StringBuilder word = new StringBuilder();
    int i = start;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (isLetter(c)) {
        word.append(c);
      } else if (isApostrophe(c) && i + 1 < text.length() && isLetter(text.charAt(i + 1))) {
        word.append('\'');
      } else {
        break;
      }
      i++;
    }
    tokens.add(Token.of(Kind.WORD, word.toString().toLowerCase(Locale.ROOT)));
    return i;
  }

  // "$" then digits with optional ",ddd" groups and an optional ".d" or ".dd".
  private static int readAmount(String text, int start, List<Token> tokens) {
    int i = digitsEnd(text, start);
    StringBuilder digits = new StringBuilder(text.substring(start, i));
    boolean wellFormed = true;
    boolean grouped = false;
    while (i + 1 < text.length() && text.charAt(i) == ',' && isDigit(text.charAt(i + 1))) {
      int groupEnd = digitsEnd(text, i + 1);
      wellFormed &= groupEnd - (i + 1) == GROUP_DIGITS;
      digits.append(text, i + 1, groupEnd);
      grouped = true;
      i = groupEnd;
    }
    wellFormed &= !grouped || (i > start && firstGroupLength(text, start) <= GROUP_DIGITS);
    String cents = "";
    if (i + 1 < text.length() && text.charAt(i) == '.' && isDigit(text.charAt(i + 1))) {
      int centsEnd = digitsEnd(text, i + 1);
      cents = text.substring(i + 1, centsEnd);
      i = centsEnd;
    }
    wellFormed &= digits.length() <= MAX_AMOUNT_DIGITS && cents.length() <= MAX_CENTS_DIGITS;
    tokens.add(wellFormed ? money(digits.toString(), cents) : malformed());
    return i;
  }

  private static int firstGroupLength(String text, int start) {
    return digitsEnd(text, start) - start;
  }

  private static Token money(String digits, String cents) {
    String plain = cents.isEmpty() ? digits : digits + "." + cents;
    try {
      return new Token(Kind.AMOUNT, plain, Money.of(plain), null);
    } catch (IllegalArgumentException e) {
      // Bounds are checked above; this keeps any Money rejection from escaping (TM-16).
      return malformed();
    }
  }

  // Digits with an optional ".d" or ".dd"; a following "%" makes it a rate from 0 to 100%.
  private static int readNumberOrRate(String text, int start, List<Token> tokens) {
    int i = digitsEnd(text, start);
    String whole = text.substring(start, i);
    String decimals = "";
    if (i + 1 < text.length() && text.charAt(i) == '.' && isDigit(text.charAt(i + 1))) {
      int decimalsEnd = digitsEnd(text, i + 1);
      decimals = text.substring(i + 1, decimalsEnd);
      i = decimalsEnd;
    }
    if (i < text.length() && text.charAt(i) == '%') {
      tokens.add(rate(whole, decimals));
      return i + 1;
    }
    tokens.add(Token.of(Kind.NUMBER, whole));
    return i;
  }

  private static Token rate(String whole, String decimals) {
    if (whole.length() > MAX_RATE_INTEGER_DIGITS || decimals.length() > MAX_RATE_DECIMALS) {
      return malformed();
    }
    String percent = decimals.isEmpty() ? whole : whole + "." + decimals;
    BigDecimal rate = new BigDecimal(percent).movePointLeft(2).setScale(RATE_SCALE);
    return rate.compareTo(BigDecimal.ONE) > 0
        ? malformed()
        : new Token(Kind.RATE, percent, null, rate);
  }

  private static Token malformed() {
    return Token.of(Kind.MALFORMED, "");
  }

  private static int digitsEnd(String text, int start) {
    int i = start;
    while (i < text.length() && isDigit(text.charAt(i))) {
      i++;
    }
    return i;
  }

  // ASCII only: other scripts' digits and letters are symbols the grammar never accepts.
  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private static boolean isLetter(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  private static boolean isApostrophe(char c) {
    return c == '\'' || c == '’';
  }

  private static boolean isSpace(char c) {
    return Character.isWhitespace(c) || Character.isSpaceChar(c);
  }
}
