#!/bin/bash

# Build the video-server Docker image with two tags:
# - latest tag for the current build
# - versioned tag taken from package.json (e.g. 0.2.0)

set -e

version=$(node -p "require('./package.json').version")

docker build -t video-server:latest -t video-server:"$version" .

if [ $? -eq 0 ]; then
    echo "Docker image built successfully!"
    echo "Tags: video-server:latest, video-server:$version"
else
    echo "Docker build failed!"
    exit 1
fi
