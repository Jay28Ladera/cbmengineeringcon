-- Used by clear-demo-data.ps1, on the office database and on the website's. Removes transactions and logs, keeps the
-- lists, accounts and settings. Only names the portal's own tables: the website's database also holds other systems.
-- No CASCADE on purpose: if a table outside this list depends on one of these, everything stops and nothing changes.
\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '20s';
-- the sync triggers skip these changes: each side is cleared by itself
SET LOCAL app.sync_origin = 'LOCAL_SYNC';
DO $$
DECLARE
  wipe text[] := ARRAY[
    'acc_bank_recon','acc_bank_stmt_line','acc_bill','acc_bill_line','acc_billing_request','acc_bir_item',
    'acc_cash_advance','acc_cash_advance_line','acc_client_billing','acc_client_billing_line','acc_collection',
    'acc_collection_line','acc_depreciation_line','acc_depreciation_run','acc_employee_job','acc_job_contract',
    'acc_journal','acc_journal_line','acc_payroll_posting','acc_pcf_replenishment','acc_pcv','acc_period_lock',
    'acc_remittance','acc_subcon_billing','acc_subcon_contract','acc_voucher','acc_voucher_line','acc_year_close',
    'chat_file','chat_group','chat_member','chat_message',
    'hr_attendance_log','hr_deduction_plan','hr_evaluation','hr_leave_request','hr_ot_request','hr_pay_adjustment',
    'hr_contract','hr_memo','hr_memo_copy','hr_payroll_period','hr_payroll_result','hr_time_entry','hr_timesheet_row',
    'inquiries','quotations','quotation_line_items','quotation_signoff',
    'inv_batch','inv_batch_take','inv_stock_adjustment','inv_stock_issue','inv_stock_issue_line','inv_stock_movement',
    'inv_stock_receipt','inv_stock_receipt_line','inv_stock_transfer','inv_tool_issue',
    'job_incident','job_issue','job_office_staff','job_orders','job_prerequisite','job_safety_record','job_site_report',
    'pos_cash_move','pos_collection','pos_delivery','pos_delivery_line','pos_expense','pos_hold','pos_payment',
    'pos_return','pos_return_line','pos_sale','pos_sale_line','pos_shift','pos_stock_move','pos_supplier_payment',
    'pos_transfer','pos_transfer_line',
    'pur_canvass','pur_canvass_item','pur_canvass_quote','pur_canvass_signoff','pur_canvass_supplier',
    'pur_material_request','pur_material_request_item','pur_purchase_order','pur_purchase_order_line',
    'sales_activity','sales_lead','sales_report',
    'sys_audit','sys_notice','web_job_application'];
  changed text[] := ARRAY['inv_material','pos_stock','pos_customer','pos_store','pur_market_price','sys_attachment','sys_attachment_data'];
  found text;
  users_before bigint;
  users_after bigint;
BEGIN
  SELECT count(*) INTO users_before FROM public.accounts;
  SELECT string_agg(format('public.%I', t), ', ') INTO found FROM unnest(wipe) t WHERE to_regclass('public.' || t) IS NOT NULL;
  EXECUTE 'TRUNCATE ' || found;

  -- files of the removed records; files of employees and fixed assets stay
  DELETE FROM public.sys_attachment WHERE owner_type NOT IN ('EMPLOYEE', 'ASSET');
  DELETE FROM public.sys_attachment_data d WHERE NOT EXISTS (SELECT 1 FROM public.sys_attachment a WHERE a.id = d.attachment_id);
  -- prices that came from a canvass, PO or receipt; typed-in prices stay
  DELETE FROM public.pur_market_price WHERE source IS DISTINCT FROM 'MANUAL';

  -- figures that came from the removed records
  UPDATE public.inv_material SET on_hand = 0, avg_cost = 0;
  UPDATE public.pos_stock SET on_hand = 0, avg_cost = 0;
  UPDATE public.pos_customer SET balance = 0;
  UPDATE public.pos_store SET last_receipt = 0;

  -- changes still waiting to sync would bring removed records back
  IF to_regclass('public.sync_change_log') IS NOT NULL THEN
    DELETE FROM public.sync_change_log WHERE table_name = ANY (wipe || changed);
  END IF;

  SELECT count(*) INTO users_after FROM public.accounts;
  IF users_before = 0 OR users_after <> users_before THEN
    RAISE EXCEPTION 'User accounts: % before, % after. Nothing was changed.', users_before, users_after;
  END IF;
END $$;
SELECT 'accounts kept: ' || (SELECT count(*) FROM accounts) || ', employees kept: ' || (SELECT count(*) FROM hr_employee)
    || ', materials kept: ' || (SELECT count(*) FROM inv_material) || ', journals left: ' || (SELECT count(*) FROM acc_journal)
    || ', sales left: ' || (SELECT count(*) FROM pos_sale) || ', activity log left: ' || (SELECT count(*) FROM sys_audit);
:finish;
