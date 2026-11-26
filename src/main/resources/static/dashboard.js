(()=>{
    'use strict';

    const byId = id => document.getElementById(id);
    const pages = ['overview', 'documents', 'ask'];
    const strategies = ['LEXICAL_ONLY', 'VECTOR_ONLY', 'HYBRID_RRF'];
    const names = {LEXICAL_ONLY: 'Lexical', VECTOR_ONLY: 'Vector', HYBRID_RRF: 'Hybrid RRF'};
    const types = {EXACT_MATCH: 'Exact match', CONCEPTUAL: 'Conceptual', MULTI_CONSTRAINT: 'Multi-constraint', OUT_OF_SCOPE: 'Out of scope'};
    const metricHelp = {
        recall_at_k: 'Share of labeled relevant chunks retrieved within the requested result count.',
        mrr: 'Average reciprocal rank of the first relevant hit. A miss scores zero.',
        p50_latency_ms: 'Median retrieval time, including embedding time when a strategy uses it.',
        p95_latency_ms: 'Retrieval time at the 95th percentile. Lower is better.',
        llm_judge_score: 'Share of judged answers supported by their quoted evidence.',
        out_of_scope_refusal_rate: 'Share of sampled out-of-scope questions correctly refused.',
        answerable_false_refusal_rate: 'Share of sampled answerable questions incorrectly refused. Lower is better.'
    };
    const chars = {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'};
    const escape = value => String(value ?? '').replace(/[&<>"']/g, ch => chars[ch]);
    const percent = value => value == null ? '—' : `${(Number(value) * 100).toFixed(1)}%`;
    const decimal = value => value == null ? '—' : Number(value).toFixed(4);
    const ms = value => value == null ? '—' : `${Number(value)} ms`;
    const statusLabel = value => value === true ? 'Passed' : value === false ? 'Regressed' : 'Benchmark';
    const tone = value => value === true ? 'good' : value === false ? 'bad' : '';
    const formatDate = value => new Date(value).toLocaleString();

    let comparisons = [];
    let trials = [];
    let metrics = [];
    let categories = [];
    let reportRequest = 0;
    let listRequest = 0;
    let statusRequest = 0;
    let activePage;

    let csrfRequest;

    async function postHeaders() {
        csrfRequest ??= fetch('/api/v1/csrf').then(response => {
            if (response.status === 404) return null;
            checkSession(response);
            if (!response.ok) throw new Error('Could not prepare the request.');
            return response.json();
        }).catch(error => {
            csrfRequest = undefined;
            throw error;
        });
        const token = await csrfRequest;
        const headers = {'Content-Type': 'application/json'};
        if (token) headers[token.headerName] = token.token;
        return headers;
    }

    function checkSession(response) {
        if (response.status === 401) {
            location.assign('/login');
            throw new Error('Sign in to continue.');
        }
    }

    async function request(path, body, {signal, accepted = []} = {}) {
        const response = await fetch(path, body === undefined ? {signal} : {
            method: 'POST', headers: await postHeaders(), body: JSON.stringify(body), signal
        });
        checkSession(response);
        if (response.status === 403 && body !== undefined) csrfRequest = undefined;
        const data = await response.json().catch(() => ({}));
        if (!response.ok && !accepted.includes(response.status)) {
            const error = new Error(data.detail || `Request failed (${response.status}).`);
            error.status = response.status;
            throw error;
        }
        return data;
    }

    function message(target, text, error = false) {
        target.textContent = text;
        target.classList.toggle('error', error);
    }

    function showPage() {
        const hash = location.hash.slice(1);
        if (hash === 'workspace') return;
        const page = pages.includes(hash) ? hash : 'overview';
        if (activePage && activePage !== page) window.scrollTo(0, 0);
        activePage = page;
        pages.forEach(id => {
            byId(id).hidden = id !== page;
        });
        document.querySelectorAll('nav a').forEach(link => {
            if (link.hash === `#${page}`) link.setAttribute('aria-current', 'page');
            else link.removeAttribute('aria-current');
        });
    }

    function metricCard(row) {
        const judge = row.llm_judge_score;
        const refusal = row.out_of_scope_refusal_rate;
        const falseRefusal = row.answerable_false_refusal_rate;
        const recallWidth = Math.max(0, Math.min(100, Number(row.recall_at_k) * 100));
        return `<article class="panel metric ${row.strategy === 'HYBRID_RRF' ? 'hybrid' : ''}">
            <div class="metric-head"><h2>${escape(names[row.strategy])}</h2>
                <span class="pill ${tone(row.passed)}">${statusLabel(row.passed)}</span></div>
            <div class="numbers">
                <div><strong>${percent(row.recall_at_k)}</strong><small class="muted">Recall@K</small>
                    <div class="bar" aria-hidden="true"><span style="width:${recallWidth}%"></span></div></div>
                <div><strong>${decimal(row.mrr)}</strong><small class="muted">MRR</small></div>
            </div>
            <div class="latency"><span><small class="muted">p50 latency</small>${ms(row.p50_latency_ms)}</span>
                <span><small class="muted">p95 latency</small>${ms(row.p95_latency_ms)}</span></div>
            ${judge != null || refusal != null || falseRefusal != null ? `<div class="generation">
                <span><small class="muted">Groundedness</small>${percent(judge)}</span>
                <span><small class="muted">Out-of-scope refusals</small>${percent(refusal)}</span>
                <span><small class="muted">False refusals</small>${percent(falseRefusal)}</span></div>` : ''}
            ${row.passed === false && row.notes ? `<details><summary>Gate details</summary><p>${escape(row.notes)}</p></details>` : ''}
            </article>`;
    }

    function groupTrials() {
        const groups = new Map();
        for (const trial of trials) {
            if (!groups.has(trial.queryId)) groups.set(trial.queryId, new Map());
            groups.get(trial.queryId).set(trial.strategy, trial);
        }
        return Array.from(groups.values());
    }

    function isRecovery(group) {
        const hybrid = group.get('HYBRID_RRF');
        const vector = group.get('VECTOR_ONLY');
        if (hybrid?.split && hybrid.recallAtK != null && vector?.recallAtK != null) {
            return hybrid.recallAtK > vector.recallAtK;
        }
        return Boolean(hybrid && vector && hybrid.expectedRanks.some(
            (rank, index) => rank != null && vector.expectedRanks[index] == null));
    }

    function renderQueries() {
        const filter = byId('query-filter').value;
        const search = byId('query-search').value.trim().toLowerCase();
        const split = categories.length ? byId('evaluation-split').value : null;
        const groups = groupTrials().filter(group => !split || group.values().next().value.split === split);
        if (split) {
            const recoveries = groups.filter(isRecovery).length;
            byId('recovery-count').innerHTML = `${recoveries}<small>of ${groups.length} queries</small>`;
            byId('show-recoveries').disabled = recoveries === 0;
        }
        const matching = groups.filter(group => {
            const first = group.values().next().value;
            const searchable = [first.query, ...first.expectedSources].join(' ').toLowerCase();
            if (search && !searchable.includes(search)) return false;
            if (filter === 'all') return true;
            if (filter === 'sampled') return [...group.values()].some(row => row.answer != null);
            if (filter === 'recovered') return isRecovery(group);
            return first.queryType === filter;
        });
        byId('query-count').textContent = `${matching.length} of ${groups.length} queries`;
        byId('queries').innerHTML = matching.map(group => {
            const first = group.values().next().value;
            const rows = strategies.map(strategy => {
                const row = group.get(strategy);
                if (!row) return '';
                const expected = row.expectedSources.map((source, index) =>
                    `<li>${escape(source)} <strong>${row.expectedRanks[index] == null ? '—' : `#${Number(row.expectedRanks[index])}`}</strong></li>`
                ).join('');
                const verdict = row.unanswerable === true ? 'Refused' :
                    row.grounded === true ? 'Grounded' : row.grounded === false ? 'Unsupported' : '—';
                return `<tr><th scope="row">${names[strategy]}</th>
                    <td>${row.firstRank == null ? '—' : `#${Number(row.firstRank)}`}</td>
                    <td>${expected ? `<ul>${expected}</ul>` : '—'}</td>
                    <td>${percent(row.recallAtK)}</td>
                    <td>${ms(row.latencyMs)}</td><td>${verdict}</td>
                    <td class="query-answer">${escape(row.answer ?? '—')}</td></tr>`;
            }).join('');
            return `<details class="query"><summary><span class="pill">${escape(types[first.queryType] ?? first.queryType)}</span>
                <span class="query-summary-text">${escape(first.query)}</span></summary>
                <div class="query-body"><table><thead><tr><th scope="col">Strategy</th><th scope="col">First hit</th>
                    <th scope="col">Expected source ranks</th><th scope="col">Recall</th><th scope="col">Latency</th><th scope="col">Verdict</th>
                    <th scope="col">Saved answer</th></tr></thead><tbody>${rows}</tbody></table></div></details>`;
        }).join('') || '<p class="empty">No saved queries match this filter.</p>';
    }

    function renderChart() {
        const selected = byId('chart-metric').value;
        const latency = selected.endsWith('_ms');
        const baseline = latency ? Math.max(1, ...metrics.map(row => Number(row[selected] ?? 0))) : 1;
        byId('metric-explainer').textContent = metricHelp[selected];
        byId('comparison-chart').innerHTML = metrics.map(row => {
            const value = row[selected];
            const formatted = latency ? ms(value) : selected === 'mrr' ? decimal(value) : percent(value);
            const width = value == null ? 0 : Math.max(0, Math.min(100, Number(value) / baseline * 100));
            const fill = row.strategy === 'HYBRID_RRF' ? 'hybrid' : row.strategy === 'VECTOR_ONLY' ? 'vector' : '';
            return `<div class="chart-row"><span>${escape(names[row.strategy])}</span>
                <div class="chart-track" aria-hidden="true"><span class="chart-fill ${fill}" style="width:${width}%"></span></div>
                <strong>${formatted}</strong></div>`;
        }).join('');
    }

    function renderCategories() {
        const split = byId('evaluation-split').value;
        const order = ['ALL', 'EXACT_MATCH', 'CONCEPTUAL', 'MULTI_CONSTRAINT', 'OUT_OF_SCOPE'];
        const bodies = order.map(category => {
            const rows = categories.filter(row => row.evaluation_split === split && row.category === category)
                .sort((a, b) => strategies.indexOf(a.strategy) - strategies.indexOf(b.strategy));
            if (!rows.length) return '';
            return `<tbody>${rows.map((row, index) => `<tr>
                ${index === 0 ? `<th scope="rowgroup" rowspan="${rows.length}">${escape(types[category] ?? 'All categories')}</th>` : ''}
                <th scope="row">${escape(names[row.strategy])}</th>
                <td>${Number(row.query_count)}</td><td>${percent(row.recall_at_k)}</td><td>${decimal(row.mrr)}</td>
                <td>${percent(row.complete_evidence_rate)}</td><td>${ms(row.p50_latency_ms)}</td>
                <td>${ms(row.p95_latency_ms)}</td></tr>`).join('')}</tbody>`;
        }).join('');
        byId('category-results').innerHTML = `<table><thead><tr>
            <th scope="col">Category</th><th scope="col">Strategy</th><th scope="col">Queries</th>
            <th scope="col">Recall@K</th><th scope="col">MRR</th><th scope="col">Complete evidence</th>
            <th scope="col">p50 latency</th><th scope="col">p95 latency</th>
            </tr></thead>${bodies}</table>`;
    }

    async function loadComparison(id) {
        const token = ++reportRequest;
        byId('report-content').hidden = true;
        message(byId('report-status'), 'Loading comparison…');
        try {
            const report = await request(`/api/v1/evaluations/comparisons/${encodeURIComponent(id)}`);
            if (token !== reportRequest) return;
            const comparison = comparisons.find(row => row.comparison_id === id);
            byId('comparison-meta').innerHTML = `<span class="pill ${tone(comparison.passed)}">${statusLabel(comparison.passed)}</span>
                <span>Top ${Number(comparison.top_k)}</span>
                ${comparison.baseline_id ? `<span title="${escape(comparison.baseline_id)}">Baseline ${escape(comparison.baseline_id.slice(0, 8))}</span>` : ''}`;
            categories = report.categories ?? [];
            byId('category-panel').hidden = !categories.length;
            byId('evaluation-split').value = 'development';
            byId('run-dataset').value = categories.length ? 'owasp-backend-v1' : 'smoke';
            if (categories.length) {
                byId('comparison-meta').insertAdjacentHTML('beforeend', '<span>Cards show development results</span>');
                renderCategories();
            }
            metrics = report.strategies;
            byId('metrics').innerHTML = metrics.map(metricCard).join('');
            trials = report.queries;
            const recoveries = groupTrials().filter(isRecovery).length;
            byId('recovery-count').innerHTML = `${recoveries}<small>of ${groupTrials().length} queries</small>`;
            byId('show-recoveries').disabled = recoveries === 0;
            byId('copy-comparison').textContent = 'Copy comparison ID';
            renderChart();
            renderQueries();
            byId('report-content').hidden = false;
            message(byId('report-status'), '');
        } catch (error) {
            if (token === reportRequest) message(byId('report-status'), error.message, true);
        }
    }

    async function loadReports(preferred) {
        const token = ++listRequest;
        ++reportRequest;
        message(byId('report-status'), 'Loading saved reports…');
        try {
            const saved = await request('/api/v1/evaluations/comparisons');
            if (token !== listRequest) return;
            comparisons = saved;
            byId('evaluate').hidden = false;
            if (!comparisons.length) {
                byId('report-content').hidden = true;
                message(byId('report-status'), 'No saved comparisons yet. Run an evaluation to create one.');
                return;
            }
            const select = byId('comparison');
            const previous = preferred || select.value;
            select.replaceChildren(...comparisons.map(row => new Option(
                `${row.dataset} · ${formatDate(row.run_at)} · ${row.comparison_id.slice(0, 8)}`, row.comparison_id
            )));
            if (comparisons.some(row => row.comparison_id === previous)) select.value = previous;
            await loadComparison(select.value);
        } catch (error) {
            if (token !== listRequest) return;
            byId('report-content').hidden = true;
            message(byId('report-status'), error.status === 404
                ? 'Evaluation reports are available when EvalRAG starts with the eval profile.'
                : error.message, error.status !== 404);
        }
    }

    async function submit(form, target, busyText, action) {
        const button = form.querySelector('[type=submit]');
        button.disabled = true;
        message(target, busyText);
        try {
            await action();
        } catch (error) {
            message(target, error.message, true);
        } finally {
            button.disabled = false;
        }
    }

    async function pollStatus(id, waitForCompletion) {
        const token = ++statusRequest;
        const target = byId('ingestion-result');
        for (let i = 0; i < 30; i++) {
            const state = await request(`/api/v1/documents/${encodeURIComponent(id)}/status`);
            if (token !== statusRequest) return;
            const status = state.status;
            const stateTone = status === 'READY' ? 'good' : status === 'FAILED' ? 'bad' : '';
            target.classList.remove('error');
            target.innerHTML = `<span class="pill ${stateTone}">${escape(status)}</span>
                <p><strong>${Number(state.chunkCount ?? 0)}</strong> indexed chunks</p>
                <p><small>${escape(state.documentId)}</small></p>
                ${status === 'FAILED' ? '<p>Ingestion failed. Submit the document again to retry.</p>' : ''}`;
            if (!waitForCompletion || status === 'READY' || status === 'FAILED') return;
            await new Promise(resolve => setTimeout(resolve, 2000));
        }
        if (token === statusRequest) target.insertAdjacentHTML('beforeend', '<p>Ingestion is still running. Check status again shortly.</p>');
    }

    function countCharacters() {
        byId('character-count').textContent = `${byId('document-text').value.length.toLocaleString()} / 100,000`;
    }

    async function loadFile(file) {
        if (!file) return;
        const status = byId('file-status');
        try {
            if (!/\.(md|txt)$/i.test(file.name)) throw new Error('Choose a .md or .txt file.');
            if (file.size > 400000) throw new Error('Choose a document up to 100,000 characters.');
            const content = await file.text();
            if (content.length > 100000) throw new Error('Choose a document up to 100,000 characters.');
            byId('document-text').value = content;
            if (!byId('document-name').value) byId('document-name').value = file.name.replace(/\.(md|txt)$/i, '');
            countCharacters();
            message(status, `Loaded ${file.name}`);
        } catch (error) {
            message(status, error.message, true);
        }
    }

    byId('source-file').addEventListener('change', event => loadFile(event.target.files[0]));
    byId('document-text').addEventListener('input', countCharacters);
    const drop = byId('drop-zone');
    drop.addEventListener('dragover', event => {
        event.preventDefault();
        drop.classList.add('dragging');
    });
    drop.addEventListener('dragleave', event => {
        if (!drop.contains(event.relatedTarget)) drop.classList.remove('dragging');
    });
    drop.addEventListener('drop', event => {
        event.preventDefault();
        drop.classList.remove('dragging');
        loadFile(event.dataTransfer.files[0]);
    });

    byId('upload-form').addEventListener('submit', event => {
        event.preventDefault();
        submit(event.currentTarget, byId('ingestion-result'), 'Submitting document…', async () => {
            const state = await request('/api/v1/documents', {
                title: byId('document-name').value.trim(), content: byId('document-text').value
            });
            byId('document-id').value = state.documentId;
            await pollStatus(state.documentId, true);
        });
    });

    byId('status-form').addEventListener('submit', event => {
        event.preventDefault();
        submit(event.currentTarget, byId('ingestion-result'), 'Checking status…',
            () => pollStatus(byId('document-id').value.trim(), false));
    });

    byId('ask-form').addEventListener('submit', event => {
        event.preventDefault();
        const target = byId('answer-result');
        submit(event.currentTarget, target, 'Finding sources and generating an answer…', async () => {
            const result = await request('/api/v1/answer', {query: byId('question').value.trim(), topK: 5});
            const citations = result.citations ?? [];
            const sources = new Set(citations.map(citation => citation.source));
            const answer = escape(result.answer).replace(/\[(\d+)\]/g, (marker, source) =>
                sources.has(Number(source)) ? `<button class="citation-ref" type="button" data-source="${Number(source)}" aria-label="Show source ${Number(source)}">${marker}</button>` : marker);
            target.innerHTML = `${result.unanswerable ? '<span class="pill">Insufficient evidence</span>' : ''}
                <p>${answer}</p>${citations.map(citation => `<article class="citation" id="citation-${Number(citation.source)}" tabindex="-1">
                <strong>[${Number(citation.source)}] ${escape(citation.headingPath || 'Source excerpt')}</strong>
                <blockquote>${escape(citation.quote)}</blockquote><code>${escape(citation.chunkId)}</code></article>`).join('')}`;
        });
    });

    byId('answer-result').addEventListener('click', event => {
        const reference = event.target.closest('.citation-ref');
        if (!reference) return;
        const citation = byId(`citation-${reference.dataset.source}`);
        if (!citation) return;
        document.querySelectorAll('.citation.active').forEach(item => item.classList.remove('active'));
        citation.classList.add('active');
        citation.scrollIntoView({block: 'nearest'});
        citation.focus({preventScroll: true});
    });

    document.querySelectorAll('.example').forEach(button => button.addEventListener('click', () => {
        byId('question').value = button.dataset.question;
        byId('question').focus();
    }));

    byId('evaluation-form').addEventListener('submit', event => {
        event.preventDefault();
        const target = byId('evaluation-status');
        submit(event.currentTarget, target, 'Running evaluation. Scored comparisons can take several minutes…', async () => {
            const baseline = byId('use-baseline').checked
                ? comparisons.find(row => row.comparison_id === byId('comparison').value) : null;
            if (byId('use-baseline').checked && !baseline) throw new Error('Select a saved baseline first.');
            const dataset = byId('run-dataset').value;
            if (baseline && (baseline.dataset === 'owasp-backend-v1') !== (dataset === 'owasp-backend-v1')) {
                throw new Error('Select a baseline from the same dataset.');
            }
            const body = {topK: baseline?.top_k ?? 5, dataset, scoreGeneration: byId('score-generation').checked};
            if (baseline) body.baselineComparisonId = baseline.comparison_id;
            const result = await request('/api/v1/evaluations/runs', body, {accepted: [422]});
            if (!result.comparisonId) throw new Error(result.detail || 'Evaluation did not return a saved comparison.');
            await loadReports(result.comparisonId);
            message(target, `Saved ${result.comparisonId.slice(0, 8)} · ${statusLabel(result.passed)}`, result.passed === false);
        });
    });

    byId('comparison').addEventListener('change', event => loadComparison(event.target.value));
    byId('refresh-reports').addEventListener('click', () => loadReports());
    byId('query-filter').addEventListener('change', renderQueries);
    byId('query-search').addEventListener('input', renderQueries);
    byId('chart-metric').addEventListener('change', renderChart);
    byId('evaluation-split').addEventListener('change', () => {
        renderCategories();
        renderQueries();
    });
    byId('show-recoveries').addEventListener('click', () => {
        byId('query-search').value = '';
        byId('query-filter').value = 'recovered';
        renderQueries();
        byId('query-filter').focus();
    });
    byId('copy-comparison').addEventListener('click', async event => {
        const button = event.currentTarget;
        const id = byId('comparison').value;
        try {
            await navigator.clipboard.writeText(id);
            button.textContent = 'Copied';
            setTimeout(() => { button.textContent = 'Copy comparison ID'; }, 1800);
        } catch {
            message(byId('report-status'), id);
        }
    });
    window.addEventListener('hashchange', showPage);
    showPage();
    loadReports();
    request('/actuator/health').then(data => {
        const indicator = byId('connection');
        if (data.status === 'UP') {
            indicator.classList.add('online');
            indicator.lastChild.textContent = ' Operational';
        } else {
            indicator.lastChild.textContent = ' Unavailable';
        }
    }).catch(() => {
        byId('connection').lastChild.textContent = ' Unavailable';
    });
})();
