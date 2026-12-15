ALTER TABLE users ADD COLUMN department VARCHAR(100) NULL;
ALTER TABLE resources ADD COLUMN department VARCHAR(100) NULL;
ALTER TABLE resources ADD COLUMN allowed_roles VARCHAR(100) NULL;

UPDATE resources
SET department = 'General'
WHERE department IS NULL;
