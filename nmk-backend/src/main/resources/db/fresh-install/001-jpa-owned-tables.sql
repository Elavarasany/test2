-- NMK Opticals fresh-install schema: JPA-owned table tranche
-- Source: schema-only Hibernate export from nmk_schema_export_tmp (MySQL 8.0.46).
-- Target: MySQL 8.4 LTS. Review and rehearse before production use.
-- This file is NOT a complete installer by itself. Apply only as part of the
-- ordered fresh-install package; SQL-owned tables, final manual-SQL deltas,
-- missing FKs/indexes, and audit triggers are handled in later files.
-- No business/demo data is inserted here.
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE `admin_action_authorizations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `action` varchar(50) NOT NULL,
  `admin_username` varchar(100) NOT NULL,
  `consumed_at` datetime(6) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `expires_at` datetime(6) NOT NULL,
  `token_hash` varchar(64) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_admin_action_token_hash` (`token_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `admin_audit_chain_state` (
  `id` int NOT NULL,
  `last_event_id` bigint DEFAULT NULL,
  `last_hash` varchar(64) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `admin_audit_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_authorities` varchar(300) DEFAULT NULL,
  `actor_username` varchar(100) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `error_type` varchar(160) DEFAULT NULL,
  `event_hash` varchar(64) NOT NULL,
  `http_method` varchar(10) NOT NULL,
  `outcome` varchar(12) NOT NULL,
  `previous_hash` varchar(64) NOT NULL,
  `remote_address` varchar(64) DEFAULT NULL,
  `request_id` varchar(100) DEFAULT NULL,
  `request_path` varchar(500) NOT NULL,
  `response_status` int NOT NULL,
  `user_agent` varchar(300) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_admin_audit_created` (`created_at`,`id`),
  KEY `idx_admin_audit_actor` (`actor_username`,`created_at`),
  KEY `idx_admin_audit_path` (`request_path`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `admin_location_assignments` (
  `admin_id` bigint NOT NULL,
  `location_id` bigint NOT NULL,
  UNIQUE KEY `uk_admin_location_assignment` (`admin_id`,`location_id`),
  KEY `FKpk9v4or3fgj6jr5db1jtis0u5` (`location_id`),
  CONSTRAINT `FKpk9v4or3fgj6jr5db1jtis0u5` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`),
  CONSTRAINT `FKrymmvrrphleqc6n2005vbib36` FOREIGN KEY (`admin_id`) REFERENCES `admins` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `admins` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `password` varchar(255) NOT NULL,
  `role` varchar(20) NOT NULL DEFAULT 'ADMIN',
  `username` varchar(255) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKmi8vkhus4xbdbqcac2jm4spvd` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `appointments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `appointment_date` date NOT NULL,
  `appointment_time` time NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `customer_name` varchar(255) NOT NULL,
  `email` varchar(255) DEFAULT NULL,
  `phone` varchar(255) NOT NULL,
  `status` varchar(255) DEFAULT NULL,
  `whatsapp_opt_in` bit(1) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `customer_identity_registry` (
  `customer_key` char(10) NOT NULL,
  `created_at` timestamp NOT NULL,
  `customer_id` char(8) NOT NULL,
  PRIMARY KEY (`customer_key`),
  UNIQUE KEY `UKnahq8gfisa7cahhsx8x0ifeqw` (`customer_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `customer_identity_sequence` (
  `id` tinyint NOT NULL,
  `next_value` int NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `customer_orders` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `address` varchar(1000) DEFAULT NULL,
  `checkout_idempotency_key` varchar(100) DEFAULT NULL,
  `checkout_request_fingerprint` varchar(64) DEFAULT NULL,
  `city` varchar(255) DEFAULT NULL,
  `courier_name` varchar(255) DEFAULT NULL,
  `nmk_customer_id` char(8) DEFAULT NULL,
  `customer_name` varchar(255) DEFAULT NULL,
  `email` varchar(255) DEFAULT NULL,
  `inventory_location_id` bigint DEFAULT NULL,
  `order_date` datetime(6) DEFAULT NULL,
  `order_status` varchar(255) DEFAULT NULL,
  `payment_creation_status` varchar(30) NOT NULL,
  `payment_status` varchar(255) DEFAULT NULL,
  `phone` varchar(255) DEFAULT NULL,
  `pincode` varchar(255) DEFAULT NULL,
  `razorpay_order_id` varchar(255) DEFAULT NULL,
  `razorpay_payment_id` varchar(255) DEFAULT NULL,
  `refund_status` varchar(30) NOT NULL,
  `reservation_expires_at` datetime(6) DEFAULT NULL,
  `reservation_type` varchar(30) DEFAULT NULL,
  `shipped_at` datetime(6) DEFAULT NULL,
  `state` varchar(255) DEFAULT NULL,
  `stock_reserved` bit(1) NOT NULL,
  `total_amount` decimal(38,2) DEFAULT NULL,
  `tracking_number` varchar(255) DEFAULT NULL,
  `tracking_token` varchar(64) DEFAULT NULL,
  `whatsapp_opt_in` bit(1) NOT NULL,
  `customer_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKs4h0nqbfw2b2w2g6vr3dobc4v` (`checkout_idempotency_key`),
  UNIQUE KEY `UKwym2lnnu2eu7oi5f6n2uwuoo` (`tracking_token`),
  KEY `FKiwewyud8svmsotwucvm94aaw8` (`customer_id`),
  CONSTRAINT `FKiwewyud8svmsotwucvm94aaw8` FOREIGN KEY (`customer_id`) REFERENCES `customers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `customers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `additional_description` text,
  `address` varchar(1000) DEFAULT NULL,
  `age` int DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `customer_name` varchar(150) DEFAULT NULL,
  `email` varchar(254) DEFAULT NULL,
  `eye_power_profile` text,
  `gender` varchar(40) DEFAULT NULL,
  `mobile_normalized` varchar(20) DEFAULT NULL,
  `mobile_number` varchar(30) DEFAULT NULL,
  `name` varchar(150) DEFAULT NULL,
  `profession` varchar(100) DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_customers_mobile_normalized` (`mobile_normalized`),
  KEY `idx_customers_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `goods_receipt_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `quantity` int NOT NULL,
  `unit_cost` decimal(12,2) NOT NULL,
  `goods_receipt_id` bigint NOT NULL,
  `purchase_order_item_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_receipt_po_item` (`goods_receipt_id`,`purchase_order_item_id`),
  KEY `FKcjs3j13g2ehqb41tlrgke98wb` (`purchase_order_item_id`),
  CONSTRAINT `FKcjs3j13g2ehqb41tlrgke98wb` FOREIGN KEY (`purchase_order_item_id`) REFERENCES `purchase_order_items` (`id`),
  CONSTRAINT `FKel2i3xb291r13xh5o28hwhqc6` FOREIGN KEY (`goods_receipt_id`) REFERENCES `goods_receipts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `goods_receipts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `receipt_number` varchar(80) NOT NULL,
  `received_by_username` varchar(100) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `purchase_order_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_receipt_number` (`receipt_number`),
  UNIQUE KEY `uk_goods_receipt_idempotency` (`idempotency_key`),
  KEY `idx_goods_receipts_po_created` (`purchase_order_id`,`created_at`),
  CONSTRAINT `FK31kyyaqb354qfc4pssihmmry5` FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `inventory_balances` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `average_unit_cost` decimal(14,4) DEFAULT NULL,
  `cost_initialized` bit(1) NOT NULL,
  `on_hand_quantity` int NOT NULL,
  `reorder_level` int NOT NULL,
  `reorder_level_updated_at` datetime(6) DEFAULT NULL,
  `reorder_level_updated_by` varchar(100) DEFAULT NULL,
  `reserved_quantity` int NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `version` bigint NOT NULL,
  `location_id` bigint NOT NULL,
  `variant_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_inventory_balance_location_variant` (`location_id`,`variant_id`),
  KEY `idx_inventory_balances_variant_id` (`variant_id`),
  CONSTRAINT `FK1mosld581c7v8p4p5dhneibvw` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`),
  CONSTRAINT `FKp8xl6cayvho5ikbsk4flmhrtc` FOREIGN KEY (`variant_id`) REFERENCES `product_variants` (`id`),
  CONSTRAINT `inventory_balances_chk_1` CHECK (((`on_hand_quantity` >= 0) and (`reserved_quantity` >= 0) and (`reserved_quantity` <= `on_hand_quantity`) and (`reorder_level` >= 0)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `inventory_locations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `address_snapshot` varchar(1000) DEFAULT NULL,
  `code` varchar(40) NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `name` varchar(150) NOT NULL,
  `stock_count_locked` tinyint(1) NOT NULL DEFAULT '0',
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_inventory_locations_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `marketing_banners` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `display_order` int NOT NULL,
  `image_url` varchar(1000) NOT NULL,
  `placement` varchar(255) NOT NULL,
  `target_url` varchar(2048) DEFAULT NULL,
  `title` varchar(120) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  CONSTRAINT `marketing_banners_chk_1` CHECK (((`display_order` >= 0) and (`display_order` <= 100000)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `offer_bars` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `background_color` varchar(7) NOT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `end_date_time` datetime(6) DEFAULT NULL,
  `message` varchar(500) NOT NULL,
  `start_date_time` datetime(6) DEFAULT NULL,
  `target_url` varchar(2048) DEFAULT NULL,
  `text_color` varchar(7) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `online_order_whatsapp_outbox` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `attempts` int NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `delivered_at` datetime(6) DEFAULT NULL,
  `event_key` varchar(100) NOT NULL,
  `event_type` varchar(30) NOT NULL,
  `last_error` varchar(1000) DEFAULT NULL,
  `next_attempt_at` datetime(6) NOT NULL,
  `order_id` bigint NOT NULL,
  `parameter_1` varchar(255) NOT NULL,
  `parameter_2` varchar(2048) DEFAULT NULL,
  `parameter_3` varchar(100) DEFAULT NULL,
  `provider_message_id` varchar(100) DEFAULT NULL,
  `recipient_phone` varchar(20) NOT NULL,
  `sent_at` datetime(6) DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `template_language` varchar(20) NOT NULL,
  `template_name` varchar(100) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_online_order_whatsapp_event` (`event_key`),
  KEY `idx_online_order_whatsapp_due` (`status`,`next_attempt_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `order_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `lens_type` varchar(255) DEFAULT NULL,
  `photochromic` bit(1) DEFAULT NULL,
  `prescription_json` text,
  `prescription_type` varchar(255) DEFAULT NULL,
  `price` decimal(38,2) DEFAULT NULL,
  `product_id` bigint DEFAULT NULL,
  `product_name` varchar(255) DEFAULT NULL,
  `quantity` int DEFAULT NULL,
  `unit_cost_snapshot` decimal(14,4) DEFAULT NULL,
  `variant_attributes_json` varchar(4000) DEFAULT NULL,
  `variant_id` bigint DEFAULT NULL,
  `variant_name` varchar(150) DEFAULT NULL,
  `variant_sku` varchar(100) DEFAULT NULL,
  `order_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `FKb2vrrqy10nnyqhb5ergl5498r` (`order_id`),
  CONSTRAINT `FKb2vrrqy10nnyqhb5ergl5498r` FOREIGN KEY (`order_id`) REFERENCES `customer_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `order_refunds` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount_paise` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `currency` varchar(3) NOT NULL,
  `initiated_by` varchar(100) DEFAULT NULL,
  `last_provider_event_id` varchar(150) DEFAULT NULL,
  `razorpay_payment_id` varchar(64) NOT NULL,
  `razorpay_refund_id` varchar(64) DEFAULT NULL,
  `reason` varchar(255) DEFAULT NULL,
  `receipt` varchar(64) DEFAULT NULL,
  `request_idempotency_key` varchar(80) DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `updated_at` datetime(6) NOT NULL,
  `order_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_order_refunds_razorpay_refund_id` (`razorpay_refund_id`),
  UNIQUE KEY `uk_order_refunds_request_key` (`request_idempotency_key`),
  UNIQUE KEY `uk_order_refunds_payment_receipt` (`razorpay_payment_id`,`receipt`),
  KEY `idx_order_refunds_order_status` (`order_id`,`status`),
  KEY `idx_order_refunds_payment_id` (`razorpay_payment_id`),
  CONSTRAINT `FKc7w1slobn9c8oupym2l6apduo` FOREIGN KEY (`order_id`) REFERENCES `customer_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_cash_movements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_username` varchar(100) NOT NULL,
  `amount` decimal(12,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `direction` varchar(3) NOT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `movement_type` varchar(30) NOT NULL,
  `reason` varchar(500) DEFAULT NULL,
  `reference_id` bigint DEFAULT NULL,
  `reference_type` varchar(40) DEFAULT NULL,
  `shift_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_cash_movement_idempotency` (`idempotency_key`),
  KEY `idx_pos_cash_movements_shift_created` (`shift_id`,`created_at`),
  CONSTRAINT `FK1hhpmef68ecvv4gukbr73k7jr` FOREIGN KEY (`shift_id`) REFERENCES `pos_shifts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_exchange_credit_settlements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(12,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `exchange_id` bigint NOT NULL,
  `replacement_sale_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_exchange_credit_exchange` (`exchange_id`),
  UNIQUE KEY `uk_pos_exchange_credit_replacement` (`replacement_sale_id`),
  KEY `idx_pos_exchange_credit_replacement` (`replacement_sale_id`),
  CONSTRAINT `FKlxje2o2hbxk4mgkgkckhtf6vv` FOREIGN KEY (`exchange_id`) REFERENCES `pos_exchanges` (`id`),
  CONSTRAINT `FKqtgowghjqepwhwwo55bc45iq0` FOREIGN KEY (`replacement_sale_id`) REFERENCES `pos_sales` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_exchanges` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actual_refund` decimal(12,2) NOT NULL,
  `amount_collected` decimal(12,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `credit_applied` decimal(12,2) NOT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `processed_by_username` varchar(100) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `replacement_value` decimal(12,2) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `returned_value` decimal(12,2) NOT NULL,
  `original_sale_id` bigint NOT NULL,
  `replacement_sale_id` bigint NOT NULL,
  `return_id` bigint NOT NULL,
  `shift_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_exchanges_return` (`return_id`),
  UNIQUE KEY `uk_pos_exchanges_replacement_sale` (`replacement_sale_id`),
  UNIQUE KEY `uk_pos_exchanges_idempotency` (`idempotency_key`),
  KEY `idx_pos_exchanges_original_created` (`original_sale_id`,`created_at`),
  KEY `idx_pos_exchanges_replacement_created` (`replacement_sale_id`,`created_at`),
  KEY `FKl81ckne2r5td1rkahsm8dtebf` (`shift_id`),
  CONSTRAINT `FKa59ro8unnlambgcpg0v02h3ln` FOREIGN KEY (`return_id`) REFERENCES `pos_returns` (`id`),
  CONSTRAINT `FKkq1dc1siqffdgf0c60pfkmees` FOREIGN KEY (`replacement_sale_id`) REFERENCES `pos_sales` (`id`),
  CONSTRAINT `FKl81ckne2r5td1rkahsm8dtebf` FOREIGN KEY (`shift_id`) REFERENCES `pos_shifts` (`id`),
  CONSTRAINT `FKn13b0frbefmktmyhu7kypvmca` FOREIGN KEY (`original_sale_id`) REFERENCES `pos_sales` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_payments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(12,2) NOT NULL,
  `change_amount` decimal(12,2) NOT NULL,
  `payment_method` varchar(20) NOT NULL,
  `tendered_amount` decimal(12,2) DEFAULT NULL,
  `transaction_reference` varchar(150) DEFAULT NULL,
  `sale_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pos_payments_sale` (`sale_id`),
  CONSTRAINT `FKimmykcq28kbsy9opi9bpcapit` FOREIGN KEY (`sale_id`) REFERENCES `pos_sales` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_refund_payments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(12,2) NOT NULL,
  `payment_method` varchar(20) NOT NULL,
  `transaction_reference` varchar(150) DEFAULT NULL,
  `return_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pos_refund_payments_return` (`return_id`),
  CONSTRAINT `FKevc6g9mfrp4yue9p14k7s22vy` FOREIGN KEY (`return_id`) REFERENCES `pos_returns` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_registers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `name` varchar(120) NOT NULL,
  `register_code` varchar(40) NOT NULL,
  `version` bigint NOT NULL,
  `location_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_register_location_code` (`location_id`,`register_code`),
  CONSTRAINT `FK6ut1hwgnc5npaytfihio9jmw4` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_return_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `disposition_reason` varchar(500) DEFAULT NULL,
  `quantity` int NOT NULL,
  `refund_amount` decimal(12,2) NOT NULL,
  `restock_disposition` varchar(20) NOT NULL,
  `unit_cost_snapshot` decimal(14,4) DEFAULT NULL,
  `unit_refund_amount` decimal(12,2) NOT NULL,
  `return_id` bigint NOT NULL,
  `sale_item_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pos_return_items_return` (`return_id`),
  KEY `idx_pos_return_items_sale_item` (`sale_item_id`),
  CONSTRAINT `FK3hfj3h9jxckbod66opxa4klfj` FOREIGN KEY (`sale_item_id`) REFERENCES `pos_sale_items` (`id`),
  CONSTRAINT `FKfy59j5vgx32jqtauc8q4i7m28` FOREIGN KEY (`return_id`) REFERENCES `pos_returns` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_returns` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `processed_by_username` varchar(100) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `refund_total` decimal(12,2) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `return_number` varchar(80) NOT NULL,
  `return_type` varchar(20) NOT NULL,
  `status` varchar(20) NOT NULL,
  `sale_id` bigint NOT NULL,
  `shift_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_returns_number` (`return_number`),
  UNIQUE KEY `uk_pos_returns_idempotency` (`idempotency_key`),
  KEY `idx_pos_returns_sale_created` (`sale_id`,`created_at`),
  KEY `idx_pos_returns_status_created_sale` (`status`,`created_at`,`sale_id`),
  KEY `FKruleo2horp9mc3hcaveujo4oc` (`shift_id`),
  CONSTRAINT `FKp7rgro768lylbqqm4vr842i48` FOREIGN KEY (`sale_id`) REFERENCES `pos_sales` (`id`),
  CONSTRAINT `FKruleo2horp9mc3hcaveujo4oc` FOREIGN KEY (`shift_id`) REFERENCES `pos_shifts` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_sale_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `lens_details_json` text,
  `lens_type` varchar(100) DEFAULT NULL,
  `line_total` decimal(12,2) NOT NULL,
  `photochromic` bit(1) DEFAULT NULL,
  `prescription_json` text,
  `prescription_type` varchar(50) DEFAULT NULL,
  `product_id` bigint NOT NULL,
  `product_name` varchar(200) NOT NULL,
  `quantity` int NOT NULL,
  `sale_type` varchar(30) NOT NULL,
  `sku` varchar(100) DEFAULT NULL,
  `unit_cost_snapshot` decimal(14,4) DEFAULT NULL,
  `unit_price` decimal(12,2) NOT NULL,
  `variant_attributes_json` text,
  `variant_id` bigint NOT NULL,
  `variant_name` varchar(255) DEFAULT NULL,
  `sale_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_pos_sale_items_sale` (`sale_id`),
  KEY `idx_pos_sale_items_product` (`product_id`),
  KEY `idx_pos_sale_items_variant` (`variant_id`),
  CONSTRAINT `FKpodkiymphmr6a9ojjh32yqavd` FOREIGN KEY (`sale_id`) REFERENCES `pos_sales` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_sales` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `balance_due` decimal(12,2) NOT NULL,
  `cashier_username` varchar(100) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `nmk_customer_id` char(8) DEFAULT NULL,
  `customer_name` varchar(150) DEFAULT NULL,
  `customer_phone` varchar(30) DEFAULT NULL,
  `discount_amount` decimal(12,2) NOT NULL,
  `discount_reason` varchar(500) DEFAULT NULL,
  `grand_total` decimal(12,2) NOT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `invoice_number` varchar(80) NOT NULL,
  `location_id` bigint NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `shift_id` bigint DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `subtotal` decimal(12,2) NOT NULL,
  `wallet_amount_earned` decimal(12,2) NOT NULL,
  `wallet_amount_redeemed` decimal(12,2) NOT NULL,
  `customer_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_sales_invoice_number` (`invoice_number`),
  UNIQUE KEY `uk_pos_sales_idempotency_key` (`idempotency_key`),
  KEY `idx_pos_sales_created_at` (`created_at`),
  KEY `idx_pos_sales_location` (`location_id`),
  KEY `idx_pos_sales_cashier` (`cashier_username`),
  KEY `idx_pos_sales_location_status_created` (`location_id`,`status`,`created_at`,`id`),
  KEY `FKi8h7ig230n8ec46xvq9sa6uyj` (`customer_id`),
  CONSTRAINT `FKi8h7ig230n8ec46xvq9sa6uyj` FOREIGN KEY (`customer_id`) REFERENCES `customers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `pos_shifts` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `cash_variance` decimal(12,2) DEFAULT NULL,
  `closed_at` datetime(6) DEFAULT NULL,
  `closed_by_username` varchar(100) DEFAULT NULL,
  `closing_cash_count` decimal(12,2) DEFAULT NULL,
  `closing_reason` varchar(500) DEFAULT NULL,
  `expected_cash` decimal(12,2) DEFAULT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `opened_at` datetime(6) NOT NULL,
  `opened_by_username` varchar(100) NOT NULL,
  `opening_float` decimal(12,2) NOT NULL,
  `status` varchar(20) NOT NULL,
  `version` bigint NOT NULL,
  `register_id` bigint NOT NULL,
  `open_register_id` bigint GENERATED ALWAYS AS (CASE WHEN `status` = 'OPEN' THEN `register_id` ELSE NULL END) STORED,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pos_shifts_open_idempotency` (`idempotency_key`),
  UNIQUE KEY `uk_pos_shifts_one_open_per_register` (`open_register_id`),
  KEY `idx_pos_shifts_register_status` (`register_id`,`status`),
  KEY `idx_pos_shifts_cashier_opened` (`opened_by_username`,`opened_at`),
  CONSTRAINT `FK5a2vn9uebw55k1icqw3dj21up` FOREIGN KEY (`register_id`) REFERENCES `pos_registers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `product_variants` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `attributes` json NOT NULL,
  `barcode` varchar(100) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `selling_price_override` decimal(12,2) DEFAULT NULL,
  `sku` varchar(100) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  `variant_name` varchar(255) NOT NULL,
  `product_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_product_variants_sku` (`sku`),
  UNIQUE KEY `uk_product_variants_barcode` (`barcode`),
  KEY `idx_product_variants_product_id` (`product_id`),
  CONSTRAINT `FKosqitn4s405cynmhb87lkvuau` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `products` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `archive_reason` varchar(450) DEFAULT NULL,
  `archived_at` datetime(6) DEFAULT NULL,
  `archived_stock_quantity` int NOT NULL,
  `category` varchar(255) DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `gender` varchar(255) DEFAULT NULL,
  `image_url` varchar(255) DEFAULT NULL,
  `name` varchar(255) NOT NULL,
  `price` decimal(10,2) NOT NULL,
  `specifications` json DEFAULT NULL,
  `stock_quantity` int NOT NULL,
  `try_on_image_url` varchar(1000) DEFAULT NULL,
  `version` bigint NOT NULL,
  `website_visible` bit(1) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `purchase_order_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `line_total` decimal(14,2) NOT NULL,
  `ordered_quantity` int NOT NULL,
  `received_quantity` int NOT NULL,
  `returned_quantity` int NOT NULL,
  `unit_cost` decimal(12,2) NOT NULL,
  `purchase_order_id` bigint NOT NULL,
  `variant_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_purchase_order_variant` (`purchase_order_id`,`variant_id`),
  KEY `FK8vvrbcsu89a1ddsrfygegjio` (`variant_id`),
  CONSTRAINT `FK8vvrbcsu89a1ddsrfygegjio` FOREIGN KEY (`variant_id`) REFERENCES `product_variants` (`id`),
  CONSTRAINT `FKo3yj8ocbw2kav38548t22hgh8` FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `purchase_orders` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `created_by_username` varchar(100) NOT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `notes` varchar(500) DEFAULT NULL,
  `order_number` varchar(80) NOT NULL,
  `ordered_at` datetime(6) DEFAULT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `status` varchar(20) NOT NULL,
  `subtotal` decimal(14,2) NOT NULL,
  `location_id` bigint NOT NULL,
  `supplier_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_purchase_order_number` (`order_number`),
  UNIQUE KEY `uk_purchase_order_idempotency` (`idempotency_key`),
  KEY `idx_purchase_orders_location_status` (`location_id`,`status`),
  KEY `FKrpdasmb8y8xs5tiy4369xpinq` (`supplier_id`),
  CONSTRAINT `FK4ns2e1gldee5hxmabqwgobrwb` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`),
  CONSTRAINT `FKrpdasmb8y8xs5tiy4369xpinq` FOREIGN KEY (`supplier_id`) REFERENCES `suppliers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `razorpay_disputes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount_deducted_paise` bigint NOT NULL,
  `amount_paise` bigint NOT NULL,
  `currency` varchar(3) NOT NULL,
  `last_provider_event_at` datetime(6) DEFAULT NULL,
  `last_provider_event_id` varchar(150) DEFAULT NULL,
  `last_provider_event_type` varchar(100) DEFAULT NULL,
  `last_synced_at` datetime(6) NOT NULL,
  `local_order_id` bigint DEFAULT NULL,
  `match_message` varchar(500) DEFAULT NULL,
  `match_status` varchar(30) NOT NULL,
  `phase` varchar(40) DEFAULT NULL,
  `provider_created_at` datetime(6) DEFAULT NULL,
  `provider_dispute_id` varchar(64) NOT NULL,
  `provider_payment_id` varchar(64) NOT NULL,
  `reason_code` varchar(100) DEFAULT NULL,
  `reason_description` varchar(500) DEFAULT NULL,
  `respond_by` datetime(6) DEFAULT NULL,
  `status` varchar(30) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_razorpay_dispute_provider_id` (`provider_dispute_id`),
  KEY `idx_razorpay_dispute_status_deadline` (`status`,`respond_by`),
  KEY `idx_razorpay_dispute_payment` (`provider_payment_id`),
  KEY `idx_razorpay_dispute_match` (`match_status`,`last_provider_event_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `razorpay_settlement_entries` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount_paise` bigint NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `credit_paise` bigint NOT NULL,
  `currency` varchar(3) NOT NULL,
  `debit_paise` bigint NOT NULL,
  `dispute_id` varchar(64) DEFAULT NULL,
  `entry_type` varchar(30) NOT NULL,
  `fee_paise` bigint NOT NULL,
  `last_synced_at` datetime(6) NOT NULL,
  `local_dispute_id` bigint DEFAULT NULL,
  `local_order_id` bigint DEFAULT NULL,
  `local_refund_id` bigint DEFAULT NULL,
  `match_message` varchar(500) DEFAULT NULL,
  `match_status` varchar(30) NOT NULL,
  `method` varchar(30) DEFAULT NULL,
  `on_hold` bit(1) NOT NULL,
  `order_id` varchar(64) DEFAULT NULL,
  `payment_id` varchar(64) DEFAULT NULL,
  `provider_created_at` datetime(6) DEFAULT NULL,
  `provider_entity_id` varchar(64) NOT NULL,
  `provider_settled_at` datetime(6) DEFAULT NULL,
  `raw_payload` text,
  `settled` bit(1) NOT NULL,
  `settlement_utr` varchar(100) DEFAULT NULL,
  `tax_paise` bigint NOT NULL,
  `settlement_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_razorpay_settlement_entry` (`settlement_id`,`provider_entity_id`,`entry_type`),
  KEY `idx_settlement_entry_payment` (`payment_id`),
  KEY `idx_settlement_entry_order` (`order_id`),
  KEY `idx_settlement_entry_match` (`match_status`,`settlement_id`),
  CONSTRAINT `FKr8g6qvvy57owlqhha6epvn5n2` FOREIGN KEY (`settlement_id`) REFERENCES `razorpay_settlements` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `razorpay_settlements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount_paise` bigint NOT NULL,
  `currency` varchar(3) NOT NULL,
  `fees_paise` bigint NOT NULL,
  `last_synced_at` datetime(6) NOT NULL,
  `manual_review_entries` int NOT NULL,
  `matched_entries` int NOT NULL,
  `net_rows_paise` bigint NOT NULL,
  `pending_entries` int NOT NULL,
  `provider_created_at` datetime(6) DEFAULT NULL,
  `provider_settlement_id` varchar(64) NOT NULL,
  `raw_payload` text,
  `reconciliation_status` varchar(30) NOT NULL,
  `settled_at` datetime(6) DEFAULT NULL,
  `status` varchar(30) NOT NULL,
  `tax_paise` bigint NOT NULL,
  `total_entries` int NOT NULL,
  `totals_balanced` bit(1) NOT NULL,
  `unmatched_entries` int NOT NULL,
  `utr` varchar(100) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_razorpay_settlement_provider_id` (`provider_settlement_id`),
  KEY `idx_razorpay_settlement_status_date` (`status`,`provider_created_at`),
  KEY `idx_razorpay_settlement_reconciliation` (`reconciliation_status`,`last_synced_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `razorpay_webhook_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `attempt_count` int NOT NULL,
  `claim_token` varchar(36) DEFAULT NULL,
  `event_id` varchar(150) NOT NULL,
  `event_type` varchar(100) NOT NULL,
  `next_attempt_at` datetime(6) DEFAULT NULL,
  `processed_at` datetime(6) DEFAULT NULL,
  `processing_error` varchar(1000) DEFAULT NULL,
  `processing_started_at` datetime(6) DEFAULT NULL,
  `raw_payload` longtext NOT NULL,
  `received_at` datetime(6) NOT NULL,
  `status` varchar(30) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_razorpay_webhook_event_id` (`event_id`),
  KEY `idx_razorpay_webhook_status_received` (`status`,`received_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `razorpay_webhook_review_actions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `action` varchar(30) NOT NULL,
  `actor_username` varchar(100) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `webhook_event_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_webhook_review_event_created` (`webhook_event_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `stock_count_lines` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `counted_at` datetime(6) DEFAULT NULL,
  `counted_by_username` varchar(100) DEFAULT NULL,
  `counted_quantity` int DEFAULT NULL,
  `snapshot_on_hand` int NOT NULL,
  `session_id` bigint NOT NULL,
  `variant_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stock_count_session_variant` (`session_id`,`variant_id`),
  KEY `idx_stock_count_lines_session` (`session_id`),
  KEY `FK3nvsj9bvj4a48n1oqpdfpvlgw` (`variant_id`),
  CONSTRAINT `FK3nvsj9bvj4a48n1oqpdfpvlgw` FOREIGN KEY (`variant_id`) REFERENCES `product_variants` (`id`),
  CONSTRAINT `FKpxywvadp4j66jmhpip7ycsrhy` FOREIGN KEY (`session_id`) REFERENCES `stock_count_sessions` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `stock_count_sessions` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `cancelled_at` datetime(6) DEFAULT NULL,
  `cancelled_by_username` varchar(100) DEFAULT NULL,
  `posted_at` datetime(6) DEFAULT NULL,
  `posted_by_username` varchar(100) DEFAULT NULL,
  `reason` varchar(500) NOT NULL,
  `started_at` datetime(6) NOT NULL,
  `started_by_username` varchar(100) NOT NULL,
  `status` varchar(20) NOT NULL,
  `submitted_at` datetime(6) DEFAULT NULL,
  `submitted_by_username` varchar(100) DEFAULT NULL,
  `location_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_stock_count_location_status` (`location_id`,`status`),
  CONSTRAINT `FKrj0mykb0emdl1xt6grs5csjog` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `stock_movements` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `actor_admin_id` bigint DEFAULT NULL,
  `actor_staff_id` bigint DEFAULT NULL,
  `created_at` datetime(6) DEFAULT NULL,
  `idempotency_key` varchar(150) NOT NULL,
  `inventory_value_delta` decimal(16,2) DEFAULT NULL,
  `movement_type` varchar(40) NOT NULL,
  `on_hand_after` int NOT NULL,
  `quantity_delta` int NOT NULL,
  `reason` varchar(500) DEFAULT NULL,
  `reference_id` bigint DEFAULT NULL,
  `reference_type` varchar(40) DEFAULT NULL,
  `reserved_after` int NOT NULL,
  `reserved_delta` int NOT NULL,
  `unit_cost` decimal(14,4) DEFAULT NULL,
  `location_id` bigint NOT NULL,
  `variant_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stock_movements_idempotency` (`idempotency_key`),
  KEY `idx_stock_movements_location_variant` (`location_id`,`variant_id`,`created_at`),
  KEY `idx_stock_movements_reference` (`reference_type`,`reference_id`),
  KEY `idx_stock_movements_actor_admin` (`actor_admin_id`),
  KEY `FKo3rdw1xgft64g9fr8d3rnbt1q` (`variant_id`),
  CONSTRAINT `FKniv07d3lqo3mf2maufterjas8` FOREIGN KEY (`location_id`) REFERENCES `inventory_locations` (`id`),
  CONSTRAINT `FKo3rdw1xgft64g9fr8d3rnbt1q` FOREIGN KEY (`variant_id`) REFERENCES `product_variants` (`id`),
  CONSTRAINT `stock_movements_chk_1` CHECK (((`on_hand_after` >= 0) and (`reserved_after` >= 0) and (`reserved_after` <= `on_hand_after`)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_bill_credit_notes` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(14,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by_username` varchar(100) NOT NULL,
  `credit_note_number` varchar(100) NOT NULL,
  `direct_supplier_return_id` bigint DEFAULT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `issue_date` date NOT NULL,
  `reason` varchar(500) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `status` varchar(20) NOT NULL,
  `supplier_bill_id` bigint NOT NULL,
  `supplier_id` bigint NOT NULL,
  `supplier_return_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_credit_note_number` (`supplier_id`,`credit_note_number`),
  UNIQUE KEY `uk_supplier_credit_note_idempotency` (`idempotency_key`),
  KEY `idx_supplier_credit_notes_bill_date` (`supplier_bill_id`,`issue_date`),
  KEY `FKmavb52e18w0uuo2iup1mm0a1r` (`supplier_return_id`),
  CONSTRAINT `FKg3lu01m8r0voy0e4be9tmp8xc` FOREIGN KEY (`supplier_bill_id`) REFERENCES `supplier_bills` (`id`),
  CONSTRAINT `FKmavb52e18w0uuo2iup1mm0a1r` FOREIGN KEY (`supplier_return_id`) REFERENCES `supplier_returns` (`id`),
  CONSTRAINT `FKtjsfktqt3e1ku6496w2u8vdwc` FOREIGN KEY (`supplier_id`) REFERENCES `suppliers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_bill_landed_cost_allocations` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `allocated_amount` decimal(14,2) NOT NULL,
  `base_goods_value` decimal(14,2) NOT NULL,
  `created_at` datetime(6) NOT NULL,
  `direct_goods_receipt_item_id` bigint DEFAULT NULL,
  `supplier_bill_id` bigint NOT NULL,
  `goods_receipt_item_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_bill_receipt_item` (`supplier_bill_id`,`goods_receipt_item_id`),
  KEY `FK5hiae61gb3bab2ydx2sib4mx6` (`goods_receipt_item_id`),
  CONSTRAINT `FK5hiae61gb3bab2ydx2sib4mx6` FOREIGN KEY (`goods_receipt_item_id`) REFERENCES `goods_receipt_items` (`id`),
  CONSTRAINT `FKc3lc79uei0h6c9gh3h9fb0kuu` FOREIGN KEY (`supplier_bill_id`) REFERENCES `supplier_bills` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_bills` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(14,2) NOT NULL,
  `attachment_url` varchar(1000) DEFAULT NULL,
  `bill_type` varchar(20) NOT NULL,
  `bill_type_label` varchar(80) DEFAULT NULL,
  `cgst` decimal(14,2) DEFAULT NULL,
  `charges` decimal(14,2) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `created_by_username` varchar(100) NOT NULL,
  `credited_amount` decimal(14,2) NOT NULL,
  `direct_goods_receipt_id` bigint DEFAULT NULL,
  `discount` decimal(14,2) DEFAULT NULL,
  `due_date` date DEFAULT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `igst` decimal(14,2) DEFAULT NULL,
  `invoice_date` date NOT NULL,
  `invoice_number` varchar(100) NOT NULL,
  `location_id` bigint DEFAULT NULL,
  `paid_amount` decimal(14,2) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `sgst` decimal(14,2) DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `purchase_order_id` bigint DEFAULT NULL,
  `supplier_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_bill_invoice` (`supplier_id`,`invoice_number`),
  UNIQUE KEY `uk_supplier_bill_idempotency` (`idempotency_key`),
  KEY `idx_supplier_bills_supplier_due` (`supplier_id`,`due_date`,`status`),
  KEY `idx_supplier_bills_po` (`purchase_order_id`),
  CONSTRAINT `FKbgeb45iq4jh44m39o3mjn61s9` FOREIGN KEY (`supplier_id`) REFERENCES `suppliers` (`id`),
  CONSTRAINT `FKmdc195xhgltrpr8xanufl5oyi` FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_payments` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `amount` decimal(14,2) NOT NULL,
  `created_by_username` varchar(100) NOT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `paid_at` datetime(6) NOT NULL,
  `payment_method` varchar(20) NOT NULL,
  `reference` varchar(160) DEFAULT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `shift_id` bigint DEFAULT NULL,
  `status` varchar(20) NOT NULL,
  `supplier_bill_id` bigint NOT NULL,
  `supplier_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_payment_idempotency` (`idempotency_key`),
  KEY `idx_supplier_payments_bill_paid` (`supplier_bill_id`,`paid_at`),
  KEY `idx_supplier_payments_supplier_paid` (`supplier_id`,`paid_at`),
  CONSTRAINT `FKchkl1ruai2s2sjmf6ovrjd9f1` FOREIGN KEY (`supplier_bill_id`) REFERENCES `supplier_bills` (`id`),
  CONSTRAINT `FKdwv3fhnvnbuvd6h2ri8iuiw2q` FOREIGN KEY (`supplier_id`) REFERENCES `suppliers` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_return_items` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `quantity` int NOT NULL,
  `unit_cost` decimal(12,2) NOT NULL,
  `purchase_order_item_id` bigint NOT NULL,
  `supplier_return_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_return_po_item` (`supplier_return_id`,`purchase_order_item_id`),
  KEY `FK82wpqfkes7f8phb29wffdpnaw` (`purchase_order_item_id`),
  CONSTRAINT `FK82wpqfkes7f8phb29wffdpnaw` FOREIGN KEY (`purchase_order_item_id`) REFERENCES `purchase_order_items` (`id`),
  CONSTRAINT `FKbpwnt2q1sphohsc2lwmikcu05` FOREIGN KEY (`supplier_return_id`) REFERENCES `supplier_returns` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `supplier_returns` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `created_at` datetime(6) NOT NULL,
  `idempotency_key` varchar(100) NOT NULL,
  `processed_by_username` varchar(100) NOT NULL,
  `reason` varchar(500) NOT NULL,
  `request_fingerprint` varchar(64) NOT NULL,
  `return_number` varchar(80) NOT NULL,
  `purchase_order_id` bigint NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_supplier_return_number` (`return_number`),
  UNIQUE KEY `uk_supplier_return_idempotency` (`idempotency_key`),
  KEY `idx_supplier_returns_po_created` (`purchase_order_id`,`created_at`),
  CONSTRAINT `FKbavvpx4qb2ads0v1rc8ug8dk7` FOREIGN KEY (`purchase_order_id`) REFERENCES `purchase_orders` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `suppliers` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `address` varchar(500) DEFAULT NULL,
  `bank_account_name` varchar(160) DEFAULT NULL,
  `bank_account_number` varchar(40) DEFAULT NULL,
  `bank_ifsc` varchar(20) DEFAULT NULL,
  `bank_name` varchar(120) DEFAULT NULL,
  `contact_name` varchar(120) DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  `email` varchar(160) DEFAULT NULL,
  `gstin` varchar(20) DEFAULT NULL,
  `name` varchar(200) NOT NULL,
  `notes` varchar(1000) DEFAULT NULL,
  `payment_terms` varchar(120) DEFAULT NULL,
  `phone` varchar(30) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_suppliers_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE `website_images` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `image_key` varchar(255) NOT NULL,
  `image_url` varchar(1000) NOT NULL,
  `title` varchar(150) NOT NULL,
  `updated_at` datetime(6) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK8dgdwpwfxysq1dwqm3effmice` (`image_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

SET FOREIGN_KEY_CHECKS = 1;
