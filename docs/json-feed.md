# JSON feed format

A feed is a list of image addresses:

```json
["https://example.com/a.jpg", "relative/b.jpg"]
```

or a list of objects:

```json
{"items": [{"url": "a.jpg", "date": "2024-05-01T10:00:00Z", "title": "Beach", "type": "image"},
           {"url": "clip.mp4", "type": "video"}]}
```

- The list can also sit under `images`, `photos`, `media`, `files` or `data`.
- Addresses may be relative to the feed.
- Dates can be ISO-8601, RFC 822, or epoch seconds or milliseconds.
