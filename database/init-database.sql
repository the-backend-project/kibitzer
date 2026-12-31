-- The user of the API and its role in the database kibitzer, run connected to it once init-server.sql has created it
-- and the login. Azure SQL Database compares the names of users and roles without regard to case, whatever the
-- collation of the database, so the user isn't named kibitzer, as the role Kibitzer is.
IF DATABASE_PRINCIPAL_ID('kibitzer_api') IS NULL
    CREATE USER [kibitzer_api] FOR LOGIN [kibitzer_api]
IF DATABASE_PRINCIPAL_ID('Kibitzer') IS NULL
    CREATE ROLE [Kibitzer]
ALTER ROLE [Kibitzer] ADD MEMBER [kibitzer_api]
GO
