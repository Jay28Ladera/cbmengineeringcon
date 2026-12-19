# CBM Portal: client comments on the system documentation (Dec 2026)

Source: the handwritten notes on "CBM Portal: Complete System Documentation". Copies (1) and (2) of the PDF hold every
note in copy (3) plus more on pages 15 to 31, so the fuller copy was used.
Where this file and CHANGES-corrections.md differ, this file is newer (approvers for leave and overtime, typed overtime).

## Set up first
1. **Organizational Chart > CBM positions**: adds the usual positions as vacant drafts, with their approval steps. Boxes
   already on the chart change only if "Set these steps" is ticked. Enter each person's name and email, create their login
   account, and publish the box. The steps start once the person activates the account. Users is only for exceptions.
   To replace someone, mark them as resigned and keep the position open, then fill in the new vacant box. The old box keeps
   the old person's rate, payslips and login, so the portal refuses to put a different person in it.
   **Position title** is a dropdown: CBM's usual positions, titles already on the chart, and "New position title". Picking one
   ticks its approval steps, and for a new box also fills in the department and who it reports to. All of it can be changed.
2. **Pay rules**: check "Withhold tax", lates allowed per month, holiday rules and grace period. Saved values are kept, so if
   "Withhold tax" is ticked now it stays ticked until you untick it.
3. **Admin expenses > Offices**: check the office names.
4. **My HR**: an account sees its payslips only if it is linked to the employee through the organizational chart.

## Sales and job orders
| Client's comment | What the portal does now |
|---|---|
| One "Project Implementation" step | Merged |
| Quotation items can be edited | Editable in draft, and again after a return |
| QS prepares, OM checks, GM approves | Enforced in that order; with no checker ticked it goes straight to the approver |
| "Return" means revision | Shown as "(Revision)", with the note |
| OM or GM records the client's answer | Others are refused |
| QS/QA creates the job order | Others are refused (administrators can) |
| Prerequisites such as the JHA | Checklist on each job order |
| Signal to proceed | "Clear to proceed", only once every prerequisite is done; work can't start before it |
| Attachments | Job orders, quotations, employees, canvasses, POs, deliveries, billings, vouchers, material requests |

## Purchasing and inventory
| Client's comment | What the portal does now |
|---|---|
| Material request flow | New Material Requests page: request, PM approves, QS/Purchasing canvasses |
| Approved, Noted and Processed by | Labels on the canvass sheet follow the notes |
| Budget, cheque or PO request | Type chosen on the order and printed on it |
| 2307 computation | Withholding shown on the order and its print |
| Supplier VAT-exempt | New choice: VAT, VAT-exempt or Non-VAT |
| Deliver to the site or the warehouse | Chosen on receiving; site deliveries are issued to the job at once. The warehouseman's name is required |
| Different suppliers per item, market prices | Already in the portal |

## HR and payroll
| Client's comment | What the portal does now |
|---|---|
| Other employment types | OJT and Project Based, or type another; "other information" per employee |
| Only Carl and Joan handle rates | Rates and pay sheets are for administrators only |
| Driver's shift past midnight | Time in and time out on different days are paired |
| Lates allowed per month | Set in Pay rules (0 = off) |
| Contribution tables and the 90,000 ceiling | Editable in Pay rules; starting figures are unchanged |
| Withholding tax | Off by default |
| Half per cut-off | Default for monthly staff, with a split per employee |
| Night differential 10% | Read from the time logs |
| Regular holiday not worked | Paid only if present before and after the holiday; can be switched off in Pay rules |
| Overtime form | HR encodes, the PM, OM or GM approves; overtime typed on the time sheet by others waits too |
| Leave types, approved by the OM | Editable on the Leave page |
| Online payslips | My HR: own payslips (locked payrolls only), file leave and overtime |
| OTP at login | Optional per user in My profile: authenticator app or email code |

## Accounting and reports
| Client's comment | What the portal does now |
|---|---|
| Separate billing approver | Its own step in Users; with nobody ticked, the payment approvers do it |
| Retention period, CWT, terms, Progress | Per job order: months, any CWT %, days and a Progress basis |
| Unliquidated balance paid in cash | Choose cash now or payroll deduction when liquidating |
| Expenses per office or store | Office on bills, petty cash and recurring expenses; totals and filter in the report |
| Other BIR items | "Other BIR items" on the BIR page. A record only; it posts nothing to the books |
| Override of closed periods | GM only: timed (1 to 72 hours), with a reason; ends by itself |
| Job order listing with dates | New report; also a quotation listing |
| Weekly, monthly, yearly reports | Date range with quick choices. Inventory Summary is a current snapshot, so it has none |
| Subcontractor Non-VAT, EWT 2% | Already in the portal |

## Database (created automatically at the next start)
- New tables: attachments, flow assignments, job prerequisites, material requests and items, leave kinds, statutory rates,
  login step, `acc_office`, `acc_bir_item`.
- `organization_node.approval_steps`, and `from_position` on `quote_approver`, `acc_payment_approver`, `pur_canvass_signer`
  and `flow_assignment` (steps given by the position rather than ticked in Users).
- New columns: `office_id` on journal lines, bill lines, petty cash vouchers and recurring expenses; `open_*` on
  `acc_period_lock`; `acc_cash_advance.balance_in_cash`; `acc_job_contract.retention_months`; others on employees, payroll
  settings, overtime requests, quotation sign-offs, job orders, suppliers, purchase orders and stock receipts.
- Every new column is optional, so existing records stay valid. Take a backup before the first start.

## To confirm with the client
1. **Regular holiday not worked.** One note says "Not paid unless worked", another says present before and after. The portal
   pays it under the second rule. Article 94 of the Labor Code generally grants this pay, so check before switching it off.
2. **The fourth office or store.** The handwriting is unclear; it was entered as "Carcar Store".
3. **Which cut-off deducts contributions.** No answer was written; it stays a setting per employee.
4. **"Lates allowed".** Read as a number of lates per month with no deduction.
