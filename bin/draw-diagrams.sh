#!/bin/sh
# Draws the diagrams of the README into docs/images: from the entity types of the API, and the deployment to Azure from
# the Pulumi program in modules/tools/deploy, under Pulumi's mocks, with a configuration of the program's own, so that
# it needs neither Pulumi nor Azure. Run it after changing any of them, and commit the diagrams.
set -e
cd "$(dirname "$0")/.."
mvn -B -q package -am -pl :kibitzer-diagrams,:kibitzer-deploy -DskipTests "$@"
java -jar modules/tools/diagrams/target/kibitzer-diagrams.jar
java -jar modules/tools/deploy/target/kibitzer-deploy.jar diagram docs/images/deployment.svg
echo docs/images/deployment.svg
