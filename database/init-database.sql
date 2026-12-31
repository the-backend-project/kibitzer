-- The user and role of kibitzer in the database kibitzer, run connected to it once init-server.sql has created it and
-- the login
IF DATABASE_PRINCIPAL_ID('kibitzer') IS NULL
    CREATE USER [kibitzer] FOR LOGIN [kibitzer]
IF DATABASE_PRINCIPAL_ID('Kibitzer') IS NULL
    CREATE ROLE [Kibitzer]
ALTER ROLE [Kibitzer] ADD MEMBER [kibitzer]
GO
