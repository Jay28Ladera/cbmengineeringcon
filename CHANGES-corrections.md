# CBM Portal: HR & Payroll corrections (Dec 2026)

> Later client comments are in CHANGES-client-comments.md. Where the two differ, that file is newer.

Based on the handwritten notes on "HR & Payroll: How It Works" (Nov 14) and the Dec 2 decision that
Carl and Joan (the only admins) are the people who handle rates and payroll.

## Access
- HR pages split. Anyone with the HR module (HR staff, PM): Employees (without rates), Biometric Device,
  Time Logs, Payroll Periods (create / change dates), Time Sheets, Holidays, Leave (file).
- Admins only (even if someone has HR ticked): Pay Sheets, Pay rules, Loans & Deductions, OT Approvals,
  Leave approve/reject and credits, lock / unlock / delete payroll period. Enforced in AccessInterceptor,
  not just hidden in the sidebar.
- Employees page: rate, rate type, rate history, contributions and tax status are hidden from non-admins,
  and a non-admin save never changes them. HR/PM can still add new people; an admin sets the rate.
- Sign-up: "Administrator" removed from the sign-up form; approving a sign-up never makes an admin
  (admin/ceo requests start as "user"). Admins are made on the Users page.

## Payroll
- Work week per employee (Employees → Payroll): 6 days (monthly × 12 ÷ 313) or 5 days (÷ 261, set in Pay rules).
  For a 5-day week, Saturdays don't count as absences.
- Driver flag per employee: OT and Sunday OT at the driver OT multiplier (Pay rules, default 1.00 = no premium);
  time logs count first-to-last punch less the break (around the clock, not the 8–5 window), 8 h REG, rest OT; no lates.
- Regular holiday not worked: daily-paid staff get one day's rate ("Regular holiday (not worked)" line) for a
  regular holiday on their working day, when they have time on that cut-off and were hired by then. Switch in Pay rules.
- OT approval: OT read from the biometric logs is held under HR → OT Approvals; only approved OT goes on the
  time sheet. OT typed by hand on the time sheet is not held. Switch in Pay rules.
- Leave: HR → Leave. HR files (kind, dates, half day, reason); an admin approves. Approved paid leave pays
  daily-paid staff one day's rate per day ("Paid leave" line) and keeps monthly staff from being absent.
  Credits per employee per year (SIL, vacation, sick, emergency); paid leave can't be approved past the credits
  once credits are set. "SIL to everyone without" gives 5 days of service incentive leave.
- Grace period: new default 15 minutes. Existing databases keep their saved value, so set it to 15 in Pay rules.

## Database
New tables (created automatically, ddl-auto=update): hr_leave_request, hr_leave_credit, hr_ot_request.
New columns: hr_employee.work_days_per_week, hr_employee.driver; hr_payroll_settings.work_days_per_year_5,
driver_ot_multiplier, pay_unworked_regular_holiday, ot_approval. Existing rows read as: 6-day week, not a driver,
261, 1.00, on, on.

## Still to confirm
- Monthly staff not paid half per cut-off (note 3).
- Which cut-off deducts contributions (note 5).
- Eligibility rule for unworked regular holidays (e.g. present the working day before) and exact driver rule.
