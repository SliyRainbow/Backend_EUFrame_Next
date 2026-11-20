-- The merchant catalogue only sells physical goods since V84.
-- Retire the unused V52 category, preserving categories that have been assigned products or children.
DELETE FROM commerce.product_category category
WHERE category.slug = 'physical'
  AND category.display_name = '实物商品'
  AND category.parent_id IS NULL
  AND NOT EXISTS (SELECT 1 FROM commerce.product product WHERE product.category_id = category.id)
  AND NOT EXISTS (SELECT 1 FROM commerce.product_category child WHERE child.parent_id = category.id);
