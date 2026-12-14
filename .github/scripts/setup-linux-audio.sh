#!/usr/bin/env bash
set -euo pipefail

# Hosted runners have no ALSA card. Give VLC a clocked output with per-stream
# volume so the native tests exercise the same transitions as a desktop.
sudo apt-get update -q
sudo apt-get install -y vlc-bin vlc-plugin-base libvlc5 pulseaudio pulseaudio-utils
pulseaudio --start --exit-idle-time=-1
pactl load-module module-null-sink sink_name=utaloom
pactl set-default-sink utaloom
pactl list short sinks
