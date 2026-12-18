docker build \
    --build-context collect-results=../data-server/scripts/collect-results \
    --build-context llm-harness=../llm-rts/harness \
    --build-context hyrts-next=../hyrts-next \
    -t ci-base-image:latest .
