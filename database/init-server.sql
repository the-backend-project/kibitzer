-- Provisions the database for local runs. In other environments the platform provides the database, and the
-- application only needs a login which is member of the role given to the migrate admin process.
--
-- This part runs on master, and creates the login and the database. init-database.sql then sets up the database,
-- connected to it, as the local server is an Azure SQL Database, where USE can't switch to another database. Both can
-- be run again: Azure SQL Database lists the logins in sys.sql_logins, not sys.server_principals, and DB_ID doesn't
-- find another database from master, so those are what is looked up.
IF NOT EXISTS (SELECT 1 FROM sys.sql_logins WHERE name = 'kibitzer_api')
    CREATE LOGIN [kibitzer_api] WITH PASSWORD = '$(KIBITZER_PASSWORD)'
GO
-- CREATE DATABASE must be the only statement of its batch in Azure SQL Database, which EXEC gives it
IF NOT EXISTS (SELECT 1 FROM sys.databases WHERE name = 'kibitzer')
    EXEC ('CREATE DATABASE [kibitzer] COLLATE Norwegian_100_CS_AS_SC_UTF8')
GO
