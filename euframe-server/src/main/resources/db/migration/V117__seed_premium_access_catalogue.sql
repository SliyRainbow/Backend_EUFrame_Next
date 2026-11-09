-- Reviewed catalogue: both plans provide the same ADULT access and differ only by duration.
INSERT INTO identity.content_access_pass_plan(name,description,max_rating,duration_days,price_points,price_amount,listed,sort_order)
SELECT '高级通行证','开放 ADULT 作品访问权限，有效期30天。','ADULT',30,620,NULL,true,0
WHERE NOT EXISTS (SELECT 1 FROM identity.content_access_pass_plan WHERE listed AND duration_days=30);

INSERT INTO identity.content_access_pass_plan(name,description,max_rating,duration_days,price_points,price_amount,listed,sort_order)
SELECT '临时高级通行证','开放 ADULT 作品访问权限，有效期15天。','ADULT',15,256,NULL,true,1
WHERE NOT EXISTS (SELECT 1 FROM identity.content_access_pass_plan WHERE listed AND duration_days=15);
