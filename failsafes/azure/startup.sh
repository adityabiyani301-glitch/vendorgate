#!/bin/sh
# Starts the website at Azure App Service, which keeps this file as /home/site/scripts/startup.sh and the program as /home/site/wwwroot/app.jar.
# Drawing the pages of a PDF needs font libraries. Only /home stays when the server starts anew, so the packages are kept there.
fonts() { fc-list 2> /dev/null | grep -qi wqy; }
if ! fonts; then
  export DEBIAN_FRONTEND=noninteractive
  mkdir -p /tmp/fonts/partial /home/fonts
  cp /home/fonts/*.deb /tmp/fonts/ 2> /dev/null && dpkg -i /tmp/fonts/*.deb > /dev/null 2>&1
  fonts || {
    apt-get update -qq \
      && apt-get install -y -qq --no-install-recommends --download-only -o Dir::Cache::archives=/tmp/fonts fontconfig fonts-dejavu-core fonts-noto-core fonts-wqy-microhei \
      && dpkg -i /tmp/fonts/*.deb > /dev/null && cp /tmp/fonts/*.deb /home/fonts/
  }
  fonts && echo "startup: the fonts are there" || echo "startup: NO FONTS, pages of a PDF cannot be drawn"
fi
# /home is storage in the network and slow, so the program runs from a copy on the disk of the server.
app=/home/site/wwwroot/app.jar
cp "$app" /tmp/app.jar && app=/tmp/app.jar
# The first look into a PDF after a start makes a list of all fonts, which takes many seconds. In /home that list stays.
# The server has 1.75 GB of memory, and Azure needs some of it for itself.
exec java -Djdk.virtualThreadScheduler.parallelism=4 -Xmx700m -Xss512k -XX:+UseSerialGC -Djava.awt.headless=true -Dpdfbox.fontcache=/home/fonts -jar "$app" --server.port="${PORT:-80}"
