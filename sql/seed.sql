-- ============================================================
-- 图书借阅管理系统预置演示数据
-- 默认账号：
--   管理员：admin / admin123
--   馆员：  librarian / lib123456
--   读者：  R2026001 ~ R2026006 / 123456
-- 密码算法：SHA-256(salt + ":" + plainPassword)
-- ============================================================

USE library_db;

-- 1. 系统参数与报警点配置
INSERT INTO system_settings (setting_key, setting_value, description) VALUES
('due_soon_days',       '3',    '还书到期提前提醒天数(天)'),
('low_stock_threshold', '2',    '图书可借库存报警阈值(册)'),
('overdue_alert_days',  '1',    '超期未还管理员跟进阈值(天)'),
('daily_fine_rate',     '0.10', '默认单日滞纳金费率(元/天)'),
('default_borrow_days', '30',   '默认借阅周期(天)'),
('max_renew_times',     '1',    '单本图书最大续借次数');

-- 2. 读者信息（统一8位卡号 R2026001~R2026006）
INSERT INTO readers (card_no, name, phone, id_number, department, register_date, total_borrow_count, unpaid_fine, status) VALUES
('R2026001', '吴潇远', '13800138001', '210102200605121234', '计算机2403班', '2026-09-01', 12, 0.00, 'NORMAL'),
('R2026002', '林知夏', '13800138002', '210102200607182345', '计算机2403班', '2026-09-02', 9,  0.00, 'NORMAL'),
('R2026003', '陈墨白', '13800138003', '210102200603093456', '软件工程2401班', '2026-09-05', 7,  1.20, 'NORMAL'),
('R2026004', '苏清晏', '13800138004', '210102200611224567', '计算机2402班', '2026-09-10', 5,  0.00, 'NORMAL'),
('R2026005', '周明远', '13800138005', '210102200601155678', '数据科学2401班', '2026-09-15', 3,  0.00, 'FROZEN'),
('R2026006', '许安宁', '13800138006', '210102200608306789', '计算机2404班', '2026-10-01', 6,  0.00, 'NORMAL');

-- 3. 馆藏图书（统一10位编号 BK20260001~BK20260014，覆盖多分类、低库存、损毁、丢失）
INSERT INTO books (book_no, title, author, publisher, publisher_contact, category, isbn, shelf_location, total_count, available_count, status, status_remark, last_borrowed_at, stock_in_date) VALUES
('BK20260001', 'Java核心技术 卷I（第12版）', 'Cay S. Horstmann', '机械工业出版社', '010-88379001', '计算机', '9787111711865', 'A区-01架-1层', 5, 3, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 2 DAY), '2026-08-20'),
('BK20260002', '深入理解Java虚拟机（第3版）', '周志明', '机械工业出版社', '010-88379001', '计算机', '9787111641247', 'A区-01架-2层', 4, 1, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 1 DAY), '2026-08-20'),
('BK20260003', 'Effective Java 中文版（第3版）', 'Joshua Bloch', '机械工业出版社', '010-88379001', '计算机', '9787111612728', 'A区-01架-3层', 3, 2, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 5 DAY), '2026-08-22'),
('BK20260004', 'MySQL必知必会（第2版）', 'Ben Forta', '人民邮电出版社', '010-81055000', '计算机', '9787115579416', 'A区-02架-1层', 4, 2, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 3 DAY), '2026-08-25'),
('BK20260005', '软件工程导论（第6版）', '张海藩', '清华大学出版社', '010-62782989', '教辅类', '9787302330981', 'B区-01架-1层', 6, 5, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 10 DAY), '2026-08-28'),
('BK20260006', '计算机网络：自顶向下方法', 'James F. Kurose', '机械工业出版社', '010-88379001', '教辅类', '9787111599715', 'B区-01架-2层', 3, 1, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 4 DAY), '2026-09-01'),
('BK20260007', '三体（全三册典藏版）', '刘慈欣', '重庆出版社', '023-61520666', '文学类', '9787229042066', 'C区-03架-1层', 4, 2, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 6 DAY), '2026-09-03'),
('BK20260008', '活着', '余华', '北京十月文艺出版社', '010-58572345', '文学类', '9787530217597', 'C区-03架-2层', 5, 4, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 8 DAY), '2026-09-05'),
('BK20260009', '浪潮之巅（第四版）', '吴军', '人民邮电出版社', '010-81055000', '科技类', '9787115514226', 'D区-01架-1层', 2, 1, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 12 DAY), '2026-09-06'),
('BK20260010', '人类简史：从动物到上帝', '尤瓦尔·赫拉利', '中信出版社', '010-84849555', '历史类', '9787508647357', 'E区-02架-1层', 3, 3, 'AVAILABLE', '', DATE_SUB(NOW(), INTERVAL 20 DAY), '2026-09-08'),
('BK20260011', '算法导论（原书第3版）', 'Thomas H. Cormen', '机械工业出版社', '010-88379001', '计算机', '9787111407010', 'A区-03架-1层', 1, 0, 'BORROWED', '', DATE_SUB(NOW(), INTERVAL 28 DAY), '2026-09-10'),
('BK20260012', '设计模式：可复用面向对象软件的基础', 'Erich Gamma', '机械工业出版社', '010-88379001', '计算机', '9787111075752', 'A区-03架-2层', 2, 0, 'DAMAGED', '书脊开裂缺页，已登记报废待补购', DATE_SUB(NOW(), INTERVAL 35 DAY), '2026-09-12'),
('BK20260013', '代码整洁之道', 'Robert C. Martin', '人民邮电出版社', '010-81055000', '计算机', '9787115216878', 'A区-03架-3层', 1, 0, 'LOST', '读者陈墨白(R2026003)借阅遗失，已按原价赔偿69.00元', DATE_SUB(NOW(), INTERVAL 40 DAY), '2026-09-15'),
('BK20260014', '明朝那些事儿（增补版）', '当年明月', '北京联合出版公司', '010-64258472', '历史类', '9787559610782', 'E区-02架-2层', 4, 4, 'AVAILABLE', '', NULL, '2026-10-01');

-- 4. 系统账号（密码使用 SHA2(CONCAT(salt, ':', plain), 256) 生成，与 Java PasswordUtil 完全一致）
INSERT INTO users (username, password_hash, salt, role, permissions, reader_card_no, display_name, status) VALUES
('admin',     SHA2('lib_salt_admin:admin123', 256),    'lib_salt_admin', 'ADMIN',  'ALL', NULL, '系统管理员', 'ACTIVE'),
('librarian', SHA2('lib_salt_lib:lib123456', 256),     'lib_salt_lib',   'ADMIN',  'BOOK_MANAGE,READER_MANAGE,BORROW_MANAGE,ALERT_VIEW,REPORT_EXPORT', NULL, '馆藏管理员', 'ACTIVE'),
('R2026001',  SHA2('lib_salt_r001:123456', 256),       'lib_salt_r001',  'READER', 'BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW', 'R2026001', '吴潇远', 'ACTIVE'),
('R2026002',  SHA2('lib_salt_r002:123456', 256),       'lib_salt_r002',  'READER', 'BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW', 'R2026002', '林知夏', 'ACTIVE'),
('R2026003',  SHA2('lib_salt_r003:123456', 256),       'lib_salt_r003',  'READER', 'BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW', 'R2026003', '陈墨白', 'ACTIVE'),
('R2026004',  SHA2('lib_salt_r004:123456', 256),       'lib_salt_r004',  'READER', 'BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW', 'R2026004', '苏清晏', 'ACTIVE'),
('R2026005',  SHA2('lib_salt_r005:123456', 256),       'lib_salt_r005',  'READER', 'BOOK_SEARCH,BORROW_SELF,PROFILE_VIEW', 'R2026005', '周明远', 'ACTIVE'),
('R2026006',  SHA2('lib_salt_r006:123456', 256),       'lib_salt_r006',  'READER', 'BOOK_SEARCH,BORROW_SELF,RENEW_SELF,PROFILE_VIEW', 'R2026006', '许安宁', 'ACTIVE');

-- 5. 借阅记录（覆盖：正常在借、2天内即将到期、已逾期5天、已归还、已续借）
INSERT INTO borrow_records (reader_card_no, book_no, borrow_date, due_date, return_date, renew_count, overdue_days, fine_rate, fine_amount, fine_paid, status, operator, remark) VALUES
('R2026001', 'BK20260001', DATE_SUB(CURDATE(), INTERVAL 5 DAY),  DATE_ADD(CURDATE(), INTERVAL 25 DAY), NULL, 0, 0, 0.10, 0.00, 1, 'BORROWED', 'admin', '正常在借'),
('R2026001', 'BK20260002', DATE_SUB(CURDATE(), INTERVAL 28 DAY), DATE_ADD(CURDATE(), INTERVAL 2 DAY),  NULL, 0, 0, 0.10, 0.00, 1, 'BORROWED', 'admin', '临近到期(2天后应还)'),
('R2026002', 'BK20260011', DATE_SUB(CURDATE(), INTERVAL 35 DAY), DATE_SUB(CURDATE(), INTERVAL 5 DAY),  NULL, 0, 5, 0.10, 0.50, 0, 'OVERDUE',  'admin', '已超期未还'),
('R2026003', 'BK20260004', DATE_SUB(CURDATE(), INTERVAL 42 DAY), DATE_SUB(CURDATE(), INTERVAL 12 DAY), DATE_SUB(CURDATE(), INTERVAL 0 DAY), 0, 12, 0.10, 1.20, 0, 'RETURNED', 'admin', '逾期归还，滞纳金待缴'),
('R2026004', 'BK20260007', DATE_SUB(CURDATE(), INTERVAL 10 DAY), DATE_ADD(CURDATE(), INTERVAL 20 DAY), NULL, 0, 0, 0.10, 0.00, 1, 'BORROWED', 'admin', '正常在借'),
('R2026002', 'BK20260001', DATE_SUB(CURDATE(), INTERVAL 29 DAY), DATE_ADD(CURDATE(), INTERVAL 1 DAY),  NULL, 0, 0, 0.10, 0.00, 1, 'BORROWED', 'librarian', '明天到期'),
('R2026006', 'BK20260008', DATE_SUB(CURDATE(), INTERVAL 45 DAY), DATE_SUB(CURDATE(), INTERVAL 15 DAY), DATE_SUB(CURDATE(), INTERVAL 20 DAY), 1, 0, 0.10, 0.00, 1, 'RETURNED', 'admin', '已续借并按期归还'),
('R2026001', 'BK20260003', DATE_SUB(CURDATE(), INTERVAL 50 DAY), DATE_SUB(CURDATE(), INTERVAL 20 DAY), DATE_SUB(CURDATE(), INTERVAL 25 DAY), 0, 0, 0.10, 0.00, 1, 'RETURNED', 'admin', '按期归还');

-- 6. 初始加密操作日志（与 OperationLogDao.append 拼接格式 100% 一致）
INSERT INTO operation_logs (operator, role, action, target_type, target_id, detail, integrity_hash) VALUES
('admin', 'ADMIN', 'SYSTEM_INIT', 'SYSTEM', 'library_db', '初始化图书借阅管理系统数据库与预置演示数据', SHA2('GENESIS|admin|ADMIN|SYSTEM_INIT|SYSTEM|library_db|初始化图书借阅管理系统数据库与预置演示数据', 256));
