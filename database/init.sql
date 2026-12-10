-- Provisions the database for local runs. In other environments the platform provides the database, and the
-- application only needs a login which is member of the role given to the migrate admin process.
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = 'kibitzer')
    CREATE LOGIN [kibitzer] WITH PASSWORD = '$(KIBITZER_PASSWORD)'
IF DB_ID('kibitzer') IS NULL
    CREATE DATABASE [kibitzer] COLLATE Norwegian_100_CS_AS_SC_UTF8
GO
USE [kibitzer]
IF DATABASE_PRINCIPAL_ID('kibitzer') IS NULL
    CREATE USER [kibitzer] FOR LOGIN [kibitzer]
IF DATABASE_PRINCIPAL_ID('Kibitzer') IS NULL
    CREATE ROLE [Kibitzer]
ALTER ROLE [Kibitzer] ADD MEMBER [kibitzer]
GO
