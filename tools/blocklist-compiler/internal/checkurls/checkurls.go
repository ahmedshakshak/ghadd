// Package checkurls probes every http(s) source of lists.yaml.
package checkurls

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net/http"
	"sort"
	"sync"
	"time"

	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/config"
	"github.com/ahmedshakshak/ghadd/tools/blocklist-compiler/internal/fetch"
)

type Result struct {
	ID     string
	URL    string
	Status int
	Lines  int
	Err    error
}

func (r Result) OK() bool { return r.Err == nil && r.Status == http.StatusOK && r.Lines > 0 }

func Run(ctx context.Context, client *http.Client, lists []config.List) []Result {
	var jobs []Result
	for _, l := range lists {
		for _, s := range l.Sources {
			if fetch.IsURL(s) {
				jobs = append(jobs, Result{ID: l.ID, URL: s})
			}
		}
	}
	var wg sync.WaitGroup
	sem := make(chan struct{}, 8)
	for i := range jobs {
		wg.Add(1)
		go func() {
			defer wg.Done()
			sem <- struct{}{}
			defer func() { <-sem }()
			probe(ctx, client, &jobs[i])
		}()
	}
	wg.Wait()
	sort.SliceStable(jobs, func(a, b int) bool { return jobs[a].ID < jobs[b].ID })
	return jobs
}

func probe(ctx context.Context, client *http.Client, r *Result) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, r.URL, nil)
	if err != nil {
		r.Err = err
		return
	}
	resp, err := client.Do(req)
	if err != nil {
		r.Err = err
		return
	}
	defer resp.Body.Close()
	r.Status = resp.StatusCode
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		r.Err = err
		return
	}
	r.Lines = bytes.Count(body, []byte("\n"))
}

func DefaultClient() *http.Client { return &http.Client{Timeout: 30 * time.Second} }

// Print writes the table and returns the number of failures.
func Print(w io.Writer, results []Result) int {
	failed := 0
	for _, r := range results {
		state := "ok"
		detail := fmt.Sprintf("%d", r.Status)
		if r.Err != nil {
			detail = r.Err.Error()
		}
		if !r.OK() {
			state = "FAIL"
			failed++
		}
		fmt.Fprintf(w, "%-5s %-24s %-24s lines=%-8d %s\n", state, r.ID, detail, r.Lines, r.URL)
	}
	return failed
}
