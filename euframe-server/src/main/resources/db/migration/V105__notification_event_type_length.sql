-- Commerce events include MERCHANT_AFTER_SALE_RETURN_SHIPPED (34 characters).
-- Widen the event discriminator without changing existing event names or routing.
ALTER TABLE message.notification ALTER COLUMN type TYPE character varying(64);
