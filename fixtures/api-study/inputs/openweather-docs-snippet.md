# OpenWeather Current Weather (docs snippet for extract eval)

Source: https://openweathermap.org/current (abbreviated for fixtures)

## API call

```
https://api.openweathermap.org/data/2.5/weather?q={city name}&appid={API key}
```

Coordinates:

```
https://api.openweathermap.org/data/2.5/weather?lat={lat}&lon={lon}&appid={API key}
```

## Parameters

| Parameter | Required | Description |
|-----------|----------|-------------|
| q | optional* | City name. Example: `London` or `London,uk` |
| lat | optional* | Latitude |
| lon | optional* | Longitude |
| appid | yes | Your unique API key |
| units | no | `standard`, `metric`, `imperial` |
| lang | no | Language code for description |

\* Either `q` or `lat`+`lon` must be provided.

## Authentication

Add your API key as the `appid` query parameter on every request.

## Example response (truncated)

```json
{
  "coord": { "lon": 37.62, "lat": 55.75 },
  "weather": [{ "id": 800, "main": "Clear", "description": "clear sky", "icon": "01d" }],
  "main": { "temp": 15.2, "feels_like": 14.1, "pressure": 1012, "humidity": 62 },
  "wind": { "speed": 3.1, "deg": 200 },
  "dt": 1710000000,
  "name": "Moscow"
}
```

## Errors

- 401 — Invalid API key
- 404 — City not found
- 429 — Too many requests (rate limit)

Free tier typically allows on the order of 60 calls per minute for Current Weather.
