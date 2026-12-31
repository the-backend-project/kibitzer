-- Provisions the database for local runs. In other environments the platform provides the database, and the
-- application only needs a login which is member of the role given to the migrate admin process.
--
-- This part runs on master, and creates the login and the database. init-database.sql then sets up the database,
-- connected to it, as the local server is an Azure SQL Database, where USE can't switch to another database. Both can
-- be run again.
IF NOT EXISTS (SELECT 1 FROM sys.server_principals WHERE name = 'kibitzer')
    CREATE LOGIN [kibitzer] WITH PASSWORD = '$(KIBITZER_PASSWORD)'
GO
-- CREATE DATABASE must be the only statement of its batch in Azure SQL Database, which EXEC gives it
IF DB_ID('kibitzer') IS NULL
    EXEC ('CREATE DATABASE [kibitzer] COLLATE Norwegian_100_CS_AS_SC_UTF8')
GO
