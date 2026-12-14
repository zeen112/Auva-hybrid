---
title: Auva Party
emoji: 🎵
colorFrom: purple
colorTo: blue
sdk: docker
app_port: 8000
pinned: false
---

# Auva Party server

The Go Listen Together server in `backend/`, running as a Docker Space.

Deploy:

1. Create a Docker Space on Hugging Face.
2. Push the contents of `backend/` plus this README to the Space repository.
3. The Space builds `backend/Dockerfile` and serves on port 8000.
4. Set any optional party environment variables in the Space settings.

The free Space sleeps after inactivity and wakes on the next request. Room state is in memory, so a sleeping or restarted Space drops live rooms; persistent social data belongs in Supabase.
