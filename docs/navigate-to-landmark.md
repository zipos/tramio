# "Take me there": opening a route planner with a landmark (29 December 2026)

**In short:** nobody can open zbiorkom.live's planner with a destination yet. The public website has none, and the app is not out. Nothing here is built. When the app is out, one link format from its author is all that is needed; until then the same button can open Google Maps, Citymapper or Jakdojade.

## zbiorkom.live today

- [Announced on 25 December](https://x.com/zbiorkomlive/status/2136450538128449758): iPhone on TestFlight on 30 December, Android open beta on 1 January.
- The website had a planner in its public code until April 2026. It never took a destination from the address.
- [Another public repository of the project](https://github.com/zbiorkom/frontend) has a website with `/planner?from=…&to=…`, each `longitude,latitude,name`, longitude first. The best clue to a future format, not a promise.
- What works today: `https://zbiorkom.live/warsaw?lat=<lat>&lon=<lon>&zoom=17` opens the live map at the landmark, without a pin, a name or a route.
- The site publishes no [association file](https://zbiorkom.live/.well-known/assetlinks.json) for apps, so an iPhone opens its links in the browser.
- Its internal planner address (`/api6/…/plan`) is not part of the open API. Do not use it without the author's permission.
- A plain link that shows none of their data should be fine under [the licence](https://api.zbiorkom.live/api6-open/license), as it sends people to them. That is our reading, not their word.

## What the beta APK would tell

Its manifest settles the package name (public sources name both `com.zbiorkom.live` and `com.zbiorkomlive`), its own scheme (`zbiorkom://` in the old code), which web addresses it claims, and whether it accepts `geo:` links. It will probably not show how a destination is written, because such an app reads that in its own code. That needs a try on a phone or the author.

Questions for the author: which link opens the planner with name, latitude and longitude, in the app and on the web; whether both will share one https address, and from when; the iPhone's bundle id; whether such a button is fine with them.

## Until then

One https link per planner, opened with a plain "open this address". That needs no list of installed apps and falls back to a web page.

| Planner | Link | Good | Bad |
|---|---|---|---|
| [Google Maps](https://developers.google.com/maps/documentation/urls/get-started) | `https://www.google.com/maps/dir/?api=1&destination=<lat>%2C<lon>&travelmode=transit` | starts from where the rider is | may show a nearby business instead of the landmark's name |
| [Citymapper](https://content.citymapper.com/news/2386) | `https://citymapper.com/directions?endcoord=<lat>%2C<lon>&endname=<name>` | keeps name and place | the website asks for the start |
| [Jakdojade](https://docs.jakdojade.pl/parameters/basic/) | `https://jakdojade.pl/warszawa?tc=<lat>:<lon>&tt=COORDINATE` | the one most people here know | the website asks for the start; never send the name with a destination alone, a known name beats the coordinate (a castle 10 km away in our test) |
| Apple Maps | `MKMapItem.openInMaps`, transit mode | keeps name and place | iPhone only; how good it is in Warsaw was not tried |

`geo:` links only show a place, they do not plan a way there. `google.navigation:` has no public transport.

**Suggested:** a "Take me there" row under the story text, which opens zbiorkom.live once its format is known and Google Maps in transit mode until then.

Tested in a desktop browser only, not in any of the phone apps.
