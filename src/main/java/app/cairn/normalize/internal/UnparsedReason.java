package app.cairn.normalize.internal;

/** Why a cost-sharing cell did not parse into a typed rule. */
enum UnparsedReason {
  /** The cell states a coinsurance minimum and maximum. */
  MINIMUM_MAXIMUM,
  /** A recognized form followed by a further condition, such as a waiver clause. */
  EXTRA_CONDITION,
  /** The cell splits its cost by setting, such as office and facility or retail and mail. */
  SETTING_SPLIT,
  /** Anything else the grammar does not know. */
  UNKNOWN_PHRASE
}
