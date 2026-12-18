# ci-dockerfile
This repo contains the Dockerfile on which the benchmarks are run.

## Building the image
Run the following script `build-image.sh`.

## Transferring image to the CI runner:
Run the following command: `docker save ci-base-image:latest | ssh root@xxx.xxx.xxx.xxx "docker load"`.
