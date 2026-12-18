# Debian 13 - Normal Setup
As root user. Debian user was the account created by the installer. Before doing anything, make sure the SSH server is enabled, and you can access the machine over it.

```bash
apt update && apt upgrade -y
apt install -y sudo tmux neovim curl wget ca-certificates ripgrep kitty-terminfo jq git
usermod -aG sudo debian
useradd --create-home runner
```

As Debian user download Forgejo Runner
```bash
export ARCH=$(uname -m | sed 's/x86_64/amd64/;s/aarch64/arm64/')
export RUNNER_VERSION=$(curl -X 'GET' https://data.forgejo.org/api/v1/repos/forgejo/runner/releases/latest | jq .name -r | cut -c 2-)
export FORGEJO_URL="https://code.forgejo.org/forgejo/runner/releases/download/v${RUNNER_VERSION}/forgejo-runner-${RUNNER_VERSION}-linux-${ARCH}"
wget -O forgejo-runner ${FORGEJO_URL} || curl -o forgejo-runner ${FORGEJO_URL}
chmod +x forgejo-runner
wget -O forgejo-runner.asc ${FORGEJO_URL}.asc || curl -o forgejo-runner.asc ${FORGEJO_URL}.asc
gpg --keyserver hkps://keys.openpgp.org --recv EB114F5E6C0DC2BCDD183550A4B61A2DC5923710
gpg --verify forgejo-runner.asc forgejo-runner && echo "✓ Verified" || echo "✗ Failed"
sudo cp forgejo-runner /usr/local/bin/forgejo-runner
forgejo-runner --version
```

As root user install Docker
```bash
apt remove $(dpkg --get-selections docker.io docker-compose docker-doc podman-docker containerd runc | cut -f1)
apt update
curl -fsSL https://download.docker.com/linux/debian/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
tee /etc/apt/sources.list.d/docker.sources <<EOF
Types: deb
URIs: https://download.docker.com/linux/debian
Suites: $(. /etc/os-release && echo "$VERSION_CODENAME")
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF

apt update && apt install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
usermod -aG docker runner
docker volume create forgejo-java-cache
```

As `runner` user place this config file "runner-config.yml" in the home dir (/home/runner/). To generate the example configuration use `forgejo-runner generate-config > config.yaml`.
```yml
log:
  # What is displayed in the output of the runner process but not sent to the Forgejo instance.
  level: info
  # What is sent to the Forgejo instance and therefore visible in the web UI for a given job.
  job_level: info

runner:
  # Where to store the registration result.
  file: .runner
  # Execute how many tasks concurrently at the same time.
  capacity: 1
  # Extra environment variables to run jobs.
  envs:
    MAVEN_OPTS: "-Dmaven.repo.local=/ci-cache/maven"
    GRADLE_USER_HOME: "/ci-cache/gradle"
  # The timeout for a job to be finished.
  timeout: 3h
  # The timeout for the runner to wait for running jobs to finish when
  # shutting down because a TERM or INT signal has been received.
  shutdown_timeout: 3h
  # Whether skip verifying the TLS certificate of the instance.
  insecure: false
  # The timeout for fetching the job from the Forgejo instance.
  fetch_timeout: 30s
  # The interval for fetching the job from the Forgejo instance.
  fetch_interval: 2s
  # The interval for reporting the job status and logs to the Forgejo instance.
  report_interval: 1s
  # The labels of a runner are used to determine which jobs the runner can run and how to run them.
  labels: [pc:docker://ci-base-image:latest]

cache:
  # When enabled, workflows will be given the ACTIONS_CACHE_URL environment variable
  # used by the https://code.forgejo.org/actions/cache action.
  enabled: true
  # The port being bound by the internal cache server. 0 means to use a random available port.
  port: 0
  # The directory to store the cache data. If empty, will be stored in $HOME/.cache/actcache.
  dir: ""
  # The IP or hostname (195.84.20.30 or example.com) to use when constructing
  # ACTIONS_CACHE_URL which is the URL of the cache proxy.
  #
  # If empty, it will be detected automatically.
  host: ""
  # The port bound by the internal cache proxy. 0 means to use a random available port.
  proxy_port: 0

container:
  # Specifies the network to which the container will connect.
  # Could be `host`, `bridge` or the name of a custom network.
  # If it's empty, create a network automatically.
  network: ""
  # Whether to create networks with IPv6 enabled. Requires the Docker daemon to be set up accordingly.
  # Only takes effect if "network" is set to "".
  enable_ipv6: false
  # Whether to use privileged mode or not when launching task containers (privileged mode is required for Docker-in-Docker).
  privileged: false
  # And other options to be used when the container is started (e.g., --volume /etc/ssl/certs:/etc/ssl/certs:ro).
  options: >-
    --volume forgejo-java-cache:/ci-cache
  # The parent directory of a job's working directory.
  # If it's empty, /workspace will be used.
  workdir_parent:
  # Volumes (including bind mounts) can be mounted to containers. Glob syntax is supported, see https://github.com/gobwas/glob
  # If you want to allow any volume, please use the following configuration:
  valid_volumes:
    - '**'
  # Overrides the docker host set by the DOCKER_HOST environment variable, and mounts on the job container.
  # If "-" or "", no docker host will be mounted in the job container
  # If "automount", an available docker host will automatically be found and mounted in the job container (e.g., /var/run/docker.sock).
  # The specified socket is mounted within the job container at /var/run/docker.sock
  docker_host: "-"
  # Pull docker image(s) even if already present
  force_pull: false
  # Rebuild local docker image(s) even if already present
  force_rebuild: false

host:
  # The parent directory of a job's working directory. If it's empty, $HOME/.cache/act/ will be used.
  workdir_parent:

server:
  # A map of connections to one or more Forgejo instances.
  connections:
    forgejo:
      url: https://git.fichtenberg.dev/
      uuid: # TODO: CHANGE THIS
      token: # TODO: CHANGE THIS
```

As root user:
```bash
tee /etc/systemd/system/forgejo-runner.service <<'EOF'
[Unit]
Description=Forgejo Runner
Documentation=https://forgejo.org/docs/latest/admin/actions/
After=docker.service

[Service]
ExecStart=/usr/local/bin/forgejo-runner daemon -c /home/runner/runner-config.yml
ExecReload=/bin/kill -s HUP $MAINPID

User=runner
WorkingDirectory=/home/runner
Restart=on-failure
TimeoutStopSec=infinity
RestartSec=10

[Install]
WantedBy=multi-user.target
EOF

systemctl daemon-reload
systemctl status forgejo-runner.service
systemctl start forgejo-runner.service
systemctl enable forgejo-runner.service
```

# Additional ROCm and llama.cpp setup

As root user:
```shell
apt install -y libatomic1 libquadmath0 python3 python3-venv python3-pip cmake clang
wget https://repo.radeon.com/rocm/rocm.gpg.key -O - | gpg --dearmor | tee /etc/apt/keyrings/rocm.gpg > /dev/null
rm gpg-key 
ls -lh /etc/apt/keyrings/
sudo tee /etc/apt/sources.list.d/amdgpu.list << EOF
deb [arch=amd64 signed-by=/etc/apt/keyrings/rocm.gpg] https://repo.radeon.com/amdgpu/31.40/ubuntu noble main
EOF

apt update && apt install linux-headers-6.12.95+deb13-amd64 amdgpu-dkms
wget https://repo.amd.com/rocm/packages-multi-arch/gpg/rocm.gpg -O - | gpg --dearmor | tee /etc/apt/keyrings/amdrocm.gpg > /dev/null
tee /etc/apt/sources.list.d/rocm.list << EOF
deb [arch=amd64 signed-by=/etc/apt/keyrings/amdrocm.gpg] https://repo.amd.com/rocm/packages-multi-arch/debian13 stable main
EOF

apt update && apt install amdrocm-core-sdk7.14-gfx1100
# if this doesn't work, you probably need to install all packages
# apt install amdrocm-core-sdk7.14
```

As debian user:
```shell
git clone https://github.com/ggml-org/llama.cpp.git && cd llama.cpp
```

<!-- TODO: huggingface CLI installation, user systemd file and model configuration -->

## Build/Upgrading llama.cpp:
```shell
systemctl --user stop llama-server@qwen.service
# in the directory of llama.cpp (if first time: git clone https://github.com/ggml-org/llama.cpp.git) 
rm -r build
git pull
HIPCXX="$(hipconfig -l)/clang" HIP_PATH="$(hipconfig -R)" cmake -S . -B build -DGGML_HIP=ON -DGPU_TARGETS=gfx1100 -DGGML_HIP_ROCWMMA_FATTN=ON -DLLAMA_OPENSSL=ON -DCMAKE_BUILD_TYPE=Release && cmake --build build --config Release -- -j 12
# don't know if this is needed
# sudo install -Dm755 build/bin/lib* -t /usr/lib/
# alternative path LD_LIBRARY_PATH=/opt/rocm/core-10.1/lib
LD_LIBRARY_PATH=/opt/rocm/core-7.14/lib ./llama.cpp/build/bin/llama-server --version
```
