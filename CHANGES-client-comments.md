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
| Lates allowed per month | Set in Pay rules (0 = off); 30 minutes late or more = absent, see Q3 below |
| Contribution tables and the 90,000 ceiling | Editable in Pay rules; starting figures are unchanged |
| Withholding tax | Off by default |
| Half per cut-off | Default for monthly staff, with a split per employee |
| Night differential 10% | Read from the time logs |
| Regular holiday not worked | Paid only if present before and after the holiday; can be switched off in Pay rules |
| Overtime form | HR encodes, the PM, OM or GM approves; overtime typed on the time sheet by others waits too |
| Leave types, approved by the OM | Editable on the Leave page |
| Online payslips | My HR: own payslips (locked payrolls only), file leave and overtime |
| OTP at login | Required for everyone, once every 7 days per browser, see Q9 below |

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
- For the answers below: table `sys_login_device`; columns `hr_payroll_settings.late_absent_minutes`,
  `hr_leave_kind.notice_days` and `needs_certificate`, `sys_settings.login_code_required` and `login_code_days`.
- Every new column is optional, so existing records stay valid. Take a backup before the first start.

## The client's answers to the 12 questions (Dec 28, 2026)
Source: "CBM Portal: Client Comments and Confirmation" (Dec 19), Part 2.

| No. | Answer | In the portal |
|---|---|---|
| Q1 Regular holiday not worked | Editable | Two switches in Pay rules: pay it or not, and only if present before and after. Both start on |
| Q2 Contributions cut-off | Either | First, second or half on each, set per employee. Starts on the second |
| Q3 Lates | Per minute; 30 minutes late = absent | Per-minute deduction after the grace period. **New:** "Absent when late by" in Pay rules (30; 0 = off). The day's regular hours aren't paid and no late minutes are deducted on top; approved overtime is still paid. Not on Sundays, rest days, holidays or a day with approved leave. To excuse someone, clear the late minutes on the time sheet |
| Q4 Drivers on Sundays | Yes, the 30% applies | Already computed this way |
| Q5 Unused leave | Expires | Credits belong to one year; nothing carries over or is paid in cash |
| Q6 Leave days | Vacation 5, filed 1 week ahead; sick 5, certificate on return to duty | **New:** days of notice and "certificate required" per leave type. Vacation with less than 7 days' notice can be filed only by someone who approves leave. Paid sick leave can't be approved until a certificate is attached (by the employee in My HR, or by HR) |
| Q7 Rate history | Carl | **New:** the step "Sees rate history" in Users. Only an administrator ticked for it sees past rates, on Employees and in the audit trail. Until Carl is ticked, nobody does |
| Q8 Other employee information | Other information | The "Other information" box |
| Q9 Login code | All employees, 1 week | **New:** everyone enters a code (by email, or the authenticator app), then that browser isn't asked for 7 days. Changing the password or email asks again. Editable in Admin > Settings > Email & system |
| Q10 QR or ID code login | ID code | **New:** the employee ID on the Organizational Chart works in place of the username. The password and the login code are still needed |
| Q11 Offices | Correct | Head Office, Manila, Mandaue, Carcar Store |
| Q12 Other BIR items | A list for record only | "Other BIR items" on the BIR page: form, amount, due date, filing date |

### Before this goes live
1. Send a test from Admin > Settings > Email & system, and check that every account has a real email address. The login code
   goes there. If email stops working and nobody can sign in, set `LOGIN_CODE_REQUIRED=false` on Render until it is fixed.
2. Users: tick "Sees rate history" for Carl.
3. Organizational Chart: fill in the employee ID of everyone who will sign in with it.
4. Pay rules: "Lates allowed per month" should be 0. Open payrolls use the 30-minute rule at once; locked ones don't change.
5. Leave: each January, give the year's vacation and sick credits with "Give to everyone without".

### Still to check with the accountant or DOLE
- Q3: an employee who is 30 minutes late and then works the rest of the day is not paid for those hours.
- Q5: the Labor Code generally requires unused service incentive leave to be paid in cash.
- Q1: Article 94 generally grants pay for an unworked regular holiday, so check before switching it off.

## CBM EDITS.xlsx (Dec 28, 2026)
Every item of the workbook, by row. Where it differs from the sections above, this section is newer.

### Sales and job orders
| Row | Request | In the portal |
|---|---|---|
| 28 | JO26-0001 | New job orders are numbered this way; 26 is the year. Existing numbers stay |
| 31 | Admin or site; admin staff on many job orders | "Admin or site" per employee. Office staff can be on several job orders; site crew on one |
| 41 | Brand and batch | On quotation lines. Used-up batches are no longer offered and stay in the material's history. The client sees the brand, not the batch |
| 45 | HR rate, general rate | Labor on quotations can use HR rates or the general rates in Settings |
| 52 | "CBM ENGINEERING (rename" | The name printed on quotations and job orders is its own setting. BIR forms, billings and vouchers keep the registered name |
| 57, 64 | Validity, salutation | Set on each quotation |
| 69 | PM requests the billing | "Request billing" on the job order notifies Accounting |
| 74 | Attachment on every billing | Required before a billing is submitted |
| 79 | Retention is over | Accounting is notified when a retention can be billed |
| 80 | Work done, not yet collected | The job order shows work and collection separately |
| 298 | Archiving | Quotations can be archived and restored |
| 340 | Report a problem | "Problem reports", also listed on the job order, with photos |

### Purchasing and inventory
| Row | Request | In the portal |
|---|---|---|
| 84, 85 | Track the quote no.; no repetition | Search canvasses by the supplier's quote no. An MRF number can be on one canvass only |
| 94, 200 | Excel or CSV upload | "Upload list" on Suppliers and Employees, with a preview before saving |
| 116 | Add VAT | "Add VAT 12%" on a supplier's quote. Suppliers are compared with VAT included |
| 132 | Material typed by hand | Yes. A name on the list links to the material |
| 145, 160 | Approved by OM; signatures | The OM approves and the GM/CEO notes. Their signatures print on the purchase order |
| 174, 185 | Who received; DR | Shown on the purchase order. The delivery receipt file is required when receiving |
| 384 to 394 | Separate stock per location | Stock, issuing and receiving by location, with transfers between them |
| 395 to 406 | Batches | Each delivery is a batch with its own price. The oldest goes out first unless one is chosen. Reorder list for low stock |
| 414 to 416 | MRF for everybody; OM and CEO approve | Two approvals, in that order |
| 428 to 432 | Markup when used on a job order | The job order is charged cost plus markup; without a job order it is an admin expense. Separate Warehouse Report |
| 443 | Show the price | On issuing and transfers |

### HR and payroll
| Row | Request | In the portal |
|---|---|---|
| 213 | Overtime: PM, OM or HR | All are notified; any one approves |
| 221, 231 | Only Joan and Carl; the rest HR | The step "Opens pay sheets, rates of deductions and pay rules". HR keeps the other HR pages |
| 237 to 261 | Loans and cash advances | PM, then OM, then CEO; HR releases with proof, and only then is it deducted. A cash advance comes off the next cut-off, a loan in installments |
| 271 | Philippine holidays | Filled in for this year and the next; add and remove freely |
| 285 to 290 | Applicants | Online form at `/apply` with résumé, cover letter and picture. They appear in HR > Applicants |
| 350, 354 | Safety department | On the list, with the same access as Engineering until changed |
| 36, 37, 358 | Suggestion, evaluation | HR > Evaluations: scores 1 to 10, strengths and suggestions. The overall grade shows on Employees. Criteria and weights are in Settings |
| 554 | Leave without a login | "Employee requests" at `/employee-requests` (`/leave-form` still opens it): leave, overtime, cash advance or loan, using the company ID only. See below |

### Employee request form (`/employee-requests`)
- The employee types their company ID and sees their name, position and leave days left. Pay and loans are never shown. The
  number of tries is limited.
- A leave filed later than its notice, or longer than the days left, turns red. It can still be sent, here, in My HR and on
  the Leave page. **This replaces the rule in Q6 that short notice was refused.** The approver sees both in red and approves
  with pay, approves without pay, or rejects.
- Leave days per year come from the leave type unless HR sets other credits for the employee.
- Overtime needs the date, hours and reason or project. The PM, the OM or HR approves it under HR › Overtime, and only then is it on
  the time sheet and paid. The day needs an open payroll period. A request already waiting for that day is changed by HR, not here.
- Cash advances and loans go to the PM, the OM, then the CEO. HR releases them. One open request of each kind at a time.
- Emails: each approver when it is their turn; HR when a loan is ready to release; the employee when it is received, decided
  and released. The employee's address comes from their account, their org chart box, and the form.
  The approver sees where the email went, or that the employee has no address. It is sent also when the approver is the employee.

### Safety on job orders (rows 350, 354)
Each job order has a **Safety** section for Engineering and Safety. The **Safety** menu puts all job orders together:
- **Overview:** each open job order with its last toolbox meeting, last inspection (marked when due) and what is still unsafe.
- **Toolbox Meetings**, **Inspections**, **Hazards & Accidents:** the lists, and where to record a new one.
- Who sees it: everyone with Implementation access, so Engineering and Safety. Single pages can be switched off in Department Access.

On the job order:
- **Toolbox meeting:** date, topic, who attended (the crew is already ticked), photos or the signed sheet.
- **Inspect:** a checklist answered OK, Not OK or N/A. Each "Not OK" needs what to fix and becomes a Safety problem on the job
  order until someone marks it resolved. People with job order access are notified.
- **Report hazard or accident:** the problem report, already set to Safety.
- While work is in progress, an inspection older than 7 days shows as due. It doesn't stop the work.
- The checklist is a starting list. Have the safety officer check it, then change it in Admin › Settings › Defaults.
- The JHA and work permit stay under Prerequisites, which must be cleared before work starts.

### Biometrics (Deli)
- Deli machines can't send their punches to the portal. Export the **Employee Attendance Record** (.xls) and upload it as is
  under HR › Time Logs › Upload file. Uploading the same dates again adds only what is new.
- Export after the last day of the cut-off, so the last time-outs are in the file.
- First upload only: under Unmatched IDs, link each machine User ID to an employee. The button there links by employee no. or name.
- Scans within 5 minutes of each other now count as one, for every machine. Before, two scans on the way out could take the
  next morning's time-in.
- Hours, lates and OT follow the shift in Pay rules. Check it against the site's real hours before sending to the time sheet.

### Accounting, reports and access
| Row | Request | In the portal |
|---|---|---|
| 33, 34, 311 to 313 | Admin and site pay; net profit | Site pay goes to the job order, admin pay to admin expenses. New Net Profit report by month, quarter or year |
| 322, 464 to 511 | Receipts required | On bills, payments, petty cash, liquidations and remittances, with a place for each signed 2307 |
| 452 | Accounting dashboard for Carl and Joan | The step "Opens the accounting dashboard". It covers the Net Profit report too |
| 458 | Green | "Mark 2307 received" |
| 530 | Access per user and feature | Single pages can be switched off per department or per user |

### Performance appraisals (from CBM's June 2026 workbook)
HR > Evaluations now follows CBM's own form instead of one evaluator scoring 1 to 5.

- **One appraisal per period**, e.g. June 2026. Each rater scores every employee from 1 to 10 on CBM's 8 criteria, with remarks.
- **Weights:** the criteria weights and the raters' weights are from the workbook. The site team and the office team have their
  own rater weights. The overall score uses the raters who are done, and shows "1 of 5 raters" until all are.
- **Rating scale:** 9 to 10 Outstanding, 8 to 8.99 Very satisfactory, 5 to 7.99 Satisfactory, below 5 Unsatisfactory.
- **Upload Excel:** reads the workbook as it is: raters, weights, teams, scores and remarks. Names that match no active employee are
  listed; fix them and upload the same file again. Scores already in the portal are kept.
- **Raters** score under Human Resources > My Appraisals and see only their own scores. HR chooses each rater's account, or types the
  scores for them. Nobody rates themselves.
- **Finish** puts the overall score on the employee's record. Reopen takes it off again.
- **Print** the evaluation form of each employee, with remarks, signatures and the purpose (annual, regularization, transfer, promotion).
- The HR tab of the workbook weighs Quality of work 10% and Company rules 20%; the other tabs use 20% and 10%. The portal uses the latter.
- **Office server:** update the website first, then the office server, before anyone finishes an appraisal. The new tables sync by
  themselves after that. If a rater scored the same person on both sides while apart, the newest score counts.
- Evaluations made before keep their 1 to 5 scores. New tables: hr_appraisal, hr_appraisal_rater, hr_appraisal_member,
  hr_appraisal_rating. New optional columns on hr_evaluation: out_of, appraisal_id.

### Sales, memos, contracts and incident reports (Carl's messages, December 2026)
- **Sales menu:** Prospects (from first contact to won or lost), Activities (calls, meetings, visits, marketing) and Reports: weekly, monthly
  and yearly, by sales person, with Excel and print. "Make an inquiry" sends a prospect to the Clients page for its quotation; when the client
  accepts the quotation, the prospect is marked as won at the quoted total.
- **HR > Memos & Warnings:** memos for everyone, a department or chosen employees; notices to explain; first, second and final written warnings.
  Employees read, sign and explain in My HR or through a private link. HR can also record a signature on paper, or that someone would not sign.
- **HR > Contracts:** probationary, regular, project-based and subcontractor contracts written from templates that CBM can change. An
  administrator signs for CBM with the signature saved in My profile, and the other side signs on the portal. Printing and recording a
  copy signed on paper (scan attached) also work.
- **Safety > Incident Reports:** printable form with photos. It stays open until the correction is done. "Hazards & Accidents" is now "Hazards".
- **Access:** departments named Sales or Marketing get the Sales menu until Department Access is saved again. Others need the Sales tick.
- **Not built yet:** the driver checklist in Implementation. It waits for CBM's own form.
- New tables: hr_memo, hr_memo_copy, hr_contract, hr_contract_template, job_incident, sales_lead, sales_activity, sales_report. They sync by themselves.

### Where the workbook changed an earlier answer
| Topic | Before | Now |
|---|---|---|
| Material requests | PM | OM, then CEO |
| Leave | OM | OM, HR or PM |
| Overtime | HR encodes; PM, OM or GM approves | PM, OM or HR |
| Stock cost | Moving average | Cost of each batch |

### Before this goes live
1. Back up the database.
2. Users: tick Carl and Joan for "Opens pay sheets, rates of deductions and pay rules" and "Opens the accounting dashboard".
   Until someone is ticked, every administrator can open them.
3. Organizational Chart: boxes already there keep their old steps. Tick again for the OM (material requests, canvass, loans),
   the PM (loans, overtime, leave), HR (overtime, leave) and the CEO (material requests, loans, canvass).
4. Employees: set "Admin or site", and the employee no. of anyone who will use the request form.
5. Holidays: compare with the yearly proclamation. Eid and local holidays are added by hand. If this year had no holidays
   entered, they are now filled in and count in payrolls that are still open.
6. Inventory: existing stock becomes one opening batch at Head Office. Move what is in Manila and Mandaue with Stock Transfer.
7. Settings: check the name on quotations, the general rates, the stock markup and the evaluation criteria.
   "Required files" can be switched off there.

### Database (created automatically at the next start)
New tables for batches, transfers, problem reports, billing requests, applicants, evaluations and holiday years. New columns
on existing tables are all optional.
