# CBM Portal: Store POS (Dec 2026)

A point of sale for the hardware and aircon supplies store, inside the portal. Online only. Store stock is separate from
the warehouse.

## Set up first (in this order)
1. **Back up the database.** The app adds the `pos_*` tables and five accounts (1090, 1120, 4025, 5015, 6155) on the next
   start. If one of those codes already exists in the Chart of Accounts for something else, change it first.
2. **Access.** Tick **Store POS** for the store's department or for each person. Departments with saved access don't get it
   by themselves.
3. **Supervisor.** Add **Store Supervisor** and **Store Cashier** on the Organizational Chart (or tick "Store supervisor" for
   a person in Users). Without one, administrators approve.
4. **Store POS > Settings** (administrator): add the store, its receipt code (can't be changed later), the discount limit
   and where the money goes. Each supervisor sets a 6-digit PIN there.
5. **Products & Prices**: scan barcodes and enter prices, or use "Price by markup" for everything that has a cost. Items come
   from Inventory > Materials. Items without a price don't appear at the till.
6. **Store Stock**: transfer from the warehouse, or enter items already on the shelves with "Count or adjust > Opening stock".
   Opening stock also posts to Opening Balance Equity, so don't enter items already in the warehouse stock; transfer those.

## A day at the counter
1. **Sell > Open shift**: count the cash in the drawer.
2. Scan or tap items. `3*4801` adds three. F2 search, F8 hold, F9 pay.
3. Pay with cash, GCash, Maya, card, bank transfer, cheque, on account, or a mix. Print the receipt (80 mm).
4. **Shifts > Close shift**: count the drawer. The cashier sees the expected cash only after counting. Closing prints the Z
   reading and posts one entry to Accounting. A shift left open from yesterday must be closed before the next sale.

## Rules the server enforces
| What | Rule |
|---|---|
| Prices | Always from the database. If a price changed while the cart was open, the sale stops and says so |
| Stock | A sale can't take more than the store has, even with two tills selling the last item |
| Double charge | Pressing Pay twice, or again after a lost connection, saves one sale |
| Discounts | Above the store's limit, a supervisor's PIN is needed |
| Voids | Only in the same open shift, with a supervisor's PIN; stock and payments go back |
| Returns | Supervisor's PIN; refund is what was really paid after discounts. Damaged items don't go back to stock |
| On account | Only for customers with a credit limit, up to that limit |
| Cash out | Pick-ups and expenses need a supervisor's PIN |
| PIN | Five wrong tries lock it for 15 minutes |
| Costs | Never sent to the till |

## Accounting
Each closed shift: cash (short or over to 6155), 1090 for e-wallet, card, bank and cheque until moved to the bank, 1120 for
customers' accounts, 4025 store sales without VAT, output VAT, 5015 cost of items sold, 1200 inventory. Transfers don't post
anything, because the value only changes place. Counts, damage and losses post right away.

- A pick-up stays in the same cash account: it moves cash from the drawer to the safe.
- Closing fails if the shift's date is in a locked period.

## Not included
- **Official BIR invoices.** The slip says it is not an official invoice. Write a BIR-registered invoice and record its number
  at payment. To issue official invoices from this POS, it must first be registered with the BIR.
- **Automatic senior and PWD discounts.** They can be entered as a discount with the ID number. VAT exemption is not computed;
  confirm with the accountant which items qualify.
- Selling offline, printing barcode labels, opening the cash drawer automatically, 2307 withheld by customers, and receiving
  supplier deliveries directly in the store.
