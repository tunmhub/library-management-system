-- ============================================================
-- 图书借阅管理系统 MySQL 8.0 数据库建表脚本
-- 统一修正原设计文档缺失表与字段长度冲突：
--   - 读者卡号统一 CHAR(8)  (例如: R2026001)
--   - 图书编号统一 CHAR(10) (例如: BK20260001)
-- ============================================================

CREATE DATABASE IF NOT EXISTS library_db
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE library_db;

SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS operation_logs;
DROP TABLE IF EXISTS borrow_records;
DROP TABLE IF EXISTS users;
DROP TABLE IF EXISTS books;
DROP TABLE IF EXISTS readers;
DROP TABLE IF EXISTS system_settings;

SET FOREIGN_KEY_CHECKS = 1;

-- 1. 读者信息表
CREATE TABLE readers (
    card_no            CHAR(8)        PRIMARY KEY COMMENT '8位唯一读者卡号',
    name               VARCHAR(20)    NOT NULL COMMENT '读者真实姓名',
    phone              VARCHAR(15)    NOT NULL COMMENT '联系电话',
    id_number          VARCHAR(18)    NULL COMMENT '身份证/学生证号',
    department         VARCHAR(50)    NOT NULL DEFAULT '' COMMENT '所属单位/班级',
    register_date      DATE           NOT NULL COMMENT '注册日期',
    total_borrow_count INT            NOT NULL DEFAULT 0 COMMENT '累计借阅次数',
    unpaid_fine        DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '未缴滞纳金(元)',
    status             ENUM('NORMAL', 'FROZEN') NOT NULL DEFAULT 'NORMAL' COMMENT '账号状态：正常/冻结',
    created_at         DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='读者信息表';

-- 2. 馆藏图书表
CREATE TABLE books (
    book_no           CHAR(10)     PRIMARY KEY COMMENT '10位唯一图书编号',
    title             VARCHAR(100) NOT NULL COMMENT '图书正式名称',
    author            VARCHAR(50)  NOT NULL COMMENT '作者姓名',
    publisher         VARCHAR(60)  NOT NULL COMMENT '出版社名称',
    publisher_contact VARCHAR(40)  NOT NULL DEFAULT '' COMMENT '出版社联系方式',
    category          VARCHAR(30)  NOT NULL COMMENT '图书分类(文学类/科技类/计算机/教辅类等)',
    isbn              VARCHAR(20)  NOT NULL COMMENT 'ISBN编号',
    shelf_location    VARCHAR(30)  NOT NULL COMMENT '书架位置',
    total_count       INT          NOT NULL DEFAULT 1 COMMENT '馆藏总数量',
    available_count   INT          NOT NULL DEFAULT 1 COMMENT '当前可借数量',
    status            ENUM('AVAILABLE', 'BORROWED', 'DAMAGED', 'LOST') NOT NULL DEFAULT 'AVAILABLE' COMMENT '图书状态：在馆/已借出/损毁/丢失',
    status_remark     VARCHAR(200) NOT NULL DEFAULT '' COMMENT '损毁/丢失台账与赔偿说明',
    last_borrowed_at  DATETIME     NULL COMMENT '最后借阅时间',
    stock_in_date     DATE         NOT NULL COMMENT '图书入库日期',
    INDEX idx_books_title (title),
    INDEX idx_books_author (author),
    INDEX idx_books_category (category),
    INDEX idx_books_publisher (publisher)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='馆藏图书表';

-- 3. 系统账号与权限表
CREATE TABLE users (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    username        VARCHAR(20)  NOT NULL UNIQUE COMMENT '登录账号(管理员账号或读者卡号)',
    password_hash   VARCHAR(128) NOT NULL COMMENT 'SHA-256加盐密码摘要',
    salt            VARCHAR(32)  NOT NULL COMMENT '随机盐值',
    role            ENUM('ADMIN', 'READER') NOT NULL DEFAULT 'READER' COMMENT '角色：系统管理员/普通读者',
    permissions     VARCHAR(255) NOT NULL DEFAULT '' COMMENT '细粒度权限列表(逗号分隔)',
    reader_card_no  CHAR(8)      NULL COMMENT '关联读者卡号',
    display_name    VARCHAR(30)  NOT NULL COMMENT '展示名称',
    status          ENUM('ACTIVE', 'LOCKED', 'DISABLED') NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态',
    failed_attempts INT          NOT NULL DEFAULT 0 COMMENT '连续密码错误次数',
    locked_until    DATETIME     NULL COMMENT '临时锁定截止时间(输错3次锁10分钟)',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_users_reader FOREIGN KEY (reader_card_no) REFERENCES readers(card_no) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统用户与权限表';

-- 4. 借阅记录表
CREATE TABLE borrow_records (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    reader_card_no  CHAR(8)        NOT NULL COMMENT '读者卡号',
    book_no         CHAR(10)       NOT NULL COMMENT '图书编号',
    borrow_date     DATE           NOT NULL COMMENT '借书日期',
    due_date        DATE           NOT NULL COMMENT '应还日期(默认+30天)',
    return_date     DATE           NULL COMMENT '实际归还日期',
    renew_count     INT            NOT NULL DEFAULT 0 COMMENT '已续借次数(最多1次)',
    overdue_days    INT            NOT NULL DEFAULT 0 COMMENT '逾期天数',
    fine_rate       DECIMAL(6, 2)  NOT NULL DEFAULT 0.10 COMMENT '单日滞纳金费率(元/天)',
    fine_amount     DECIMAL(10, 2) NOT NULL DEFAULT 0.00 COMMENT '核算滞纳金(元)',
    fine_paid       TINYINT(1)     NOT NULL DEFAULT 1 COMMENT '滞纳金是否已结清',
    status          ENUM('BORROWED', 'RETURNED', 'OVERDUE', 'LOST') NOT NULL DEFAULT 'BORROWED' COMMENT '借阅状态',
    operator        VARCHAR(20)    NOT NULL DEFAULT 'admin' COMMENT '经办管理员',
    remark          VARCHAR(200)   NOT NULL DEFAULT '' COMMENT '备注',
    created_at      DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_borrow_reader (reader_card_no),
    INDEX idx_borrow_book (book_no),
    INDEX idx_borrow_status_due (status, due_date),
    CONSTRAINT fk_borrow_reader FOREIGN KEY (reader_card_no) REFERENCES readers(card_no) ON DELETE RESTRICT,
    CONSTRAINT fk_borrow_book FOREIGN KEY (book_no) REFERENCES books(book_no) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='图书借阅记录表';

-- 5. 操作日志加密留痕表
CREATE TABLE operation_logs (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    operator       VARCHAR(20) NOT NULL COMMENT '操作人账号',
    role           VARCHAR(20) NOT NULL COMMENT '操作人角色',
    action         VARCHAR(50) NOT NULL COMMENT '操作类型',
    target_type    VARCHAR(30) NOT NULL COMMENT '目标类型',
    target_id      VARCHAR(50) NOT NULL DEFAULT '' COMMENT '目标编号',
    detail         TEXT        NOT NULL COMMENT '操作详情',
    integrity_hash VARCHAR(64) NOT NULL COMMENT 'SHA-256哈希链防篡改摘要',
    created_at     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_logs_created (created_at),
    INDEX idx_logs_operator (operator)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='管理员与核心操作加密留痕日志表';

-- 6. 预警点与系统参数配置表
CREATE TABLE system_settings (
    setting_key   VARCHAR(50)  PRIMARY KEY,
    setting_value VARCHAR(100) NOT NULL,
    description   VARCHAR(120) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='报警点与业务规则配置表';
