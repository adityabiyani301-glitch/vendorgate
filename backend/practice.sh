#!/bin/sh
# Starts the app once while the image is built, uses it for a moment and stops it again. Java writes down what it has
# loaded, so every later start takes far less time. That matters on a free server, which falls asleep after 15 minutes.
# The large downloads are kept as well, because drawing them takes minutes on a small server.
#
# practice.sh <folder for both>     in the folder with the unpacked app, with DATABASE_URL set to an empty database
site=http://localhost:${PORT:-8080}
get() { curl -sf -m 60 -o /dev/null "$site$1" || echo "practice: no answer from $1"; }

# Nothing listens on port 9, so no mail and no file leaves this place. The app only gets to know its way to the internet.
export GEMINI_API_KEY=practice APP_AI_BASEURL=http://127.0.0.1:9 BREVO_API_KEY=practice MAIL_FROM=practice@example.com APP_MAIL_BASEURL=http://127.0.0.1:9
export MANAGEMENT_ENDPOINT_SHUTDOWN_ACCESS=unrestricted MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,shutdown
java -XX:AOTCacheOutput=new.aot -jar vendorgate.jar &
app=$!
until curl -sf -m 5 -o /dev/null $site/actuator/health; do
  sleep 1
  kill -0 $app 2> /dev/null || { echo "practice: the app did not start"; exit 1; }
done

for page in / /brand/sentinel-logo.svg /api/version /api/status /api/stats "/api/cases?size=25" /api/try-samples /api/vendors /api/vendors/countries /api/fraud-list; do get "$page"; done
for sample in TRY-02 EDGE-05 EDGE-08; do curl -sf -m 60 -o /dev/null -X POST -H "Content-Type: application/json" -d "{}" $site/api/try-samples/$sample || echo "practice: $sample was not taken"; done
for i in $(seq 60); do curl -s -m 60 $site/api/stats | grep -q '"processing":0' && break; sleep 1; done
for id in $(curl -s -m 60 "$site/api/cases?size=25" | grep -o '"id":"[0-9a-f-]*"' | cut -d'"' -f4); do
  for part in "" /like /marks /sheet /original /report.pdf; do get "/api/cases/$id$part"; done
  file=$(curl -s -m 60 $site/api/cases/$id | grep -o '"files":\[{"id":"[0-9a-f-]*"' | cut -d'"' -f6)
  curl -sf -m 60 -o photo.jpg "$site/api/files/$file/page/1" && for what in preview recognise; do curl -sf -m 60 -o /dev/null -F "file=@photo.jpg" $site/api/$what || echo "practice: $what failed"; done
done
for page in /api/mailboxes /api/mailboxes/messages; do get "$page"; done

# The names are those in ApiController. Half of a file would be worse than none.
for name in test-cases foreign-test-cases pack; do
  curl -sf -m 400 -o new.zip $site/api/samples/$name.zip && mv new.zip "$1/$(echo $name | sed 's/^pack$/pack-15/').zip" || echo "practice: $name.zip was not made"
done

curl -sf -m 60 -X POST $site/actuator/shutdown
wait $app
mv new.aot "$1/app.aot"
ls -l "$1"
