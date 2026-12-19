# CBM Portal: Store POS (Dec 2026)

A point of sale for the hardware and aircon supplies store, inside the portal. The store is a **separate business**: its own
items, stock, suppliers, expenses and books. It is not connected to CBM's warehouse, Materials, Purchasing or Accounting.
More stores can be added later. Online only.

## Set up first (in this order)
1. **Back up the database, and stop every running copy of the portal before updating.** The next start adds the `pos_*`
   tables. If the first version of the POS was already used, it also copies the items that version sold from Materials into
   the store's own list, with their prices and barcodes.
2. **Access.** Tick **Store POS** for the store's department or for each person.
3. **Supervisor.** Add **Store Supervisor** and **Store Cashier** on the Organizational Chart (or tick "Store supervisor" for
   a person in Users). Without one, administrators approve.
4. **Store POS > Settings** (administrator): add the store with its registered name, TIN, whether it is VAT-registered, its
   receipt code (can't be changed later) and discount limit. Each supervisor sets a 6-digit PIN there.
5. **Products & Prices**: add items, or use "Upload a list" with an Excel or CSV file. The file can carry the cost and
   quantity already on the shelves. One wrong row and nothing is saved, so fix it and upload again.
6. **Deliveries & Suppliers**: add the suppliers. New deliveries go straight into the store's stock.

## A day at the counter
1. **Sell > Open shift**: count the cash in the drawer.
2. Scan or tap items. `3*4801` adds three. F2 search, F8 hold, F9 pay.
3. Pay with cash, GCash, Maya, card, bank transfer, cheque, on account, or a mix. Print the receipt (80 mm).
4. **Shifts > Close shift**: count the drawer. The cashier sees the expected cash only after counting.

## Rules the server enforces
| What | Rule |
|---|---|
| Prices | Always from the database. If a price changed while the cart was open, the sale stops and says so |
| Stock | A sale can't take more than the store has, even with two tills selling the last item |
| Double charge | Pressing Pay twice, or again after a lost connection, saves one sale |
| Discounts | Above the store's limit, a supervisor's PIN is needed |
| Voids | Only in the same open shift, with a supervisor's PIN; stock and payments go back |
| Returns | Supervisor's PIN; only in the store that sold it; refund is what was really paid. Damaged items don't go back to stock |
| On account | Only for customers with a credit limit, up to that limit |
| Cash out | Pick-ups and expenses need a supervisor's PIN |
| Codes | A code or barcode can belong to one item only |
| Deliveries | A mistake is cancelled, not edited: the items leave the stock and its payments are cancelled |
| Costs | Never sent to the till |

## The store's books (Store Reports)
Net sales, less VAT, cost of items, stock differences and losses, cash short or over, and expenses = net income. Also what
customers owe, what is owed to suppliers, and the value of the stock today. Choose one store or all.

- A supplier's 12% VAT is kept apart from the cost when the store is VAT-registered.
- Expenses paid from the drawer appear in Store Expenses by themselves. Paying a supplier is not an expense: the cost
  counts when the item is sold.
- The accounts 1090, 1120, 4025, 5015 and 6155 from the first version are no longer used. If they are already in CBM's Chart
  of Accounts and have no entries, they can be deactivated.

## With more than one store
Stock, receipt numbers, shifts, deliveries and reports are per store, and stock can be transferred between stores. The item
list, prices, suppliers and customers (with what they owe) are shared by all stores.

## Not included
- **Official BIR invoices.** The slip says it is not an official invoice. Write a BIR-registered invoice and record its number
  at payment. To issue official invoices from this POS, it must first be registered with the BIR.
- **Automatic senior and PWD discounts.** They can be entered as a discount with the ID number. VAT exemption is not computed;
  confirm with the accountant which items qualify.
- Limiting a cashier or supervisor to one store, different prices per store, returning items to a supplier, selling offline,
  printing barcode labels, opening the cash drawer automatically, and 2307 withheld by customers.
