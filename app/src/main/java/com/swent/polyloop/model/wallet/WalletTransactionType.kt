// Made with Claude.

package com.swent.polyloop.model.wallet

/** The kinds of line in the transaction history of the Wallet screen. */
enum class WalletTransactionType {
  /** The user added PP by recharging (simulated payment). The amount is positive. */
  RECHARGE,

  /**
   * The price of a rental: negative for the borrower when it is held at request, positive for the
   * lender when they are paid. A price given back before [RENTAL_PRICE_RELEASED] existed has this
   * type too, with a positive amount.
   */
  RENTAL_PAYMENT,

  /**
   * The price held at request was given back to the borrower, after a decline, an expiry or a
   * cancel. The amount is positive.
   */
  RENTAL_PRICE_RELEASED,

  /**
   * A late-return fee was taken from the held deposit and paid to the lender. It is recorded only
   * for the lender, with a positive amount; the borrower gets no line for it, because the fee comes
   * out of the held deposit.
   */
  LATE_FEE,

  /** A deposit was reserved from the balance. The amount is negative. */
  DEPOSIT_HELD,

  /**
   * A deposit was released back to the balance. The amount is positive and is only what remains of
   * the deposit after late fees.
   */
  DEPOSIT_RELEASED,

  /** A deposit was split between the two parties after a dispute. */
  DEPOSIT_SPLIT,

  /**
   * A deposit went to the lender because the item is Lost: what remained after the late fees (see
   * "Late returns" in ARCHITECTURE.md). It is recorded only for the lender, with a positive amount;
   * the borrower gets no line, because the deposit already left `available` when it was held.
   */
  DEPOSIT_FORFEITED,
}
