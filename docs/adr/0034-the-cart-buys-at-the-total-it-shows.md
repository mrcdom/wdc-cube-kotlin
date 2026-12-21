# 0034. The cart buys at the total it shows

- **Date:** 2026-12-01
- **Status:** Accepted; amended by [0052](0052-a-presenter-asks-and-tells-through-the-applications-dialogs.md): the changed total is told in a warning alert, not in the cart's notice

## Context

A cart keeps, for each product, the price it had when it went in (`CartItem.price`; a cart restored from the session reads the prices again). The purchase is priced by the server: the item repository takes each product's current price as it inserts the item. A price changed between "add to cart" and "buy" was charged as it now is, and the user — who confirmed the total on the screen — found another on the receipt, with no word about it.

## Decision

**When the user asks to buy, the cart reads the current prices again and buys only if the total they give is the one on the screen.**

- `CartPresenter.onBuy` runs `ProductPricesQuery` (one query for the cart's products), then `CartManager.reprice`, and compares the total shown before and after, in cents.
- **The same total: it buys, and says nothing.** The user is told only when what they see differs.
- **Another total: nothing is bought.** The rows and the total take the current prices and the cart shows a notice (`error.cartPricesChanged`) asking to check the new total and buy again; the next "buy" goes through if nothing changed again.
- A product that no longer exists leaves the cart, with the notice the cart already had for it, and nothing is bought on that try.

## Consequences

- What the user confirms is what is charged, but for one window: the read and the purchase are two steps, and a price changed between them is charged as the server has it. Closing it would mean sending the expected prices with the purchase for the server to refuse on a mismatch — a change of the API and of its policy, not made.
- Prices that changed and still add up to the total shown are bought without a notice: the rule is about the value shown.
- The cart saved in the session holds products and quantities, not prices: nothing of it changes.
