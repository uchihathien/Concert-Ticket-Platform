-- ledger-service: tài khoản 2020 "Phải trả hoàn tiền" của nền tảng.
--
-- AccountCode.REFUND_PAYABLE đã có trong code từ đầu nhưng V0100 KHÔNG seed nó (chỉ seed 1010, 1020, 2030, 4010,
-- 5010, 5020), vì chưa có luồng nào ghi vào đó. Luồng hoàn tiền thì có: khi đơn được hoàn, sổ cái đảo bút toán N1
-- vào 2020 (khoản nền tảng nợ khách), và khi admin chuyển khoản xong thì 2020 giảm đối ứng với tiền (1010).
-- Thiếu dòng này, LedgerRepository.platformAccountId ném "Thiếu tài khoản nền tảng 2020" và consumer kẹt.
--
-- Idempotent (WHERE NOT EXISTS): chạy trên database đã có dòng do ai đó tạo tay cũng không lỗi.
INSERT INTO ledger_accounts (id, code, name, account_type, normal_balance, owner_type)
SELECT gen_random_uuid(), '2020', 'Phai tra hoan tien', 'LIABILITY', 'CREDIT', 'PLATFORM'
 WHERE NOT EXISTS (
     SELECT 1 FROM ledger_accounts WHERE code = '2020' AND owner_type = 'PLATFORM');
