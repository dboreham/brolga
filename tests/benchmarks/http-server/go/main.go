// A small shop: GET /orders/N looks 60 products up, filters and sorts them, and answers with JSON.
package main

import (
	"cmp"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"slices"
	"strconv"
)

const products = 20_000

type product struct {
	id    int
	name  string
	shelf string
	cents int
	stock int
}

type line struct {
	ID    int    `json:"id"`
	Name  string `json:"name"`
	Shelf string `json:"shelf"`
	Count int    `json:"count"`
	Cents int64  `json:"cents"`
}

type order struct {
	Order int    `json:"order"`
	Lines []line `json:"lines"`
	Cents int64  `json:"cents"`
}

type shop struct {
	catalogue map[int]product
}

func newShop() *shop {
	catalogue := make(map[int]product, products)
	for id := range products {
		catalogue[id] = product{
			id:    id,
			name:  fmt.Sprintf("Product %q", strconv.Itoa(id)),
			shelf: fmt.Sprintf("shelf-%d", id%97),
			cents: 100 + id*7919%9_900,
			stock: id * 31 % 11,
		}
	}
	return &shop{catalogue: catalogue}
}

func (s *shop) lines(number int) []line {
	found := make([]line, 0, 60)
	seed := uint64(number)
	for range 60 {
		seed = seed*6364136223846793005 + 1442695040888963407
		p := s.catalogue[int(seed>>33)%products]
		if p.stock == 0 {
			continue
		}
		count := int(seed>>60) + 1
		found = append(found, line{ID: p.id, Name: p.name, Shelf: p.shelf, Count: count, Cents: int64(count) * int64(p.cents)})
	}
	slices.SortFunc(found, func(a, b line) int {
		return cmp.Or(cmp.Compare(b.Cents, a.Cents), cmp.Compare(a.ID, b.ID))
	})
	return found[:min(len(found), 20)]
}

func (s *shop) order(w http.ResponseWriter, r *http.Request) {
	number, err := strconv.Atoi(r.PathValue("number"))
	if err != nil {
		http.Error(w, "not an order number", http.StatusBadRequest)
		return
	}
	answer := order{Order: number, Lines: s.lines(number)}
	for _, l := range answer.Lines {
		answer.Cents += l.Cents
	}
	body, err := json.Marshal(answer)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	w.Write(body)
}

func main() {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /orders/{number}", newShop().order)
	listener, err := net.Listen("tcp", "127.0.0.1:"+os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	fmt.Println("ready")
	log.Fatal(http.Serve(listener, mux))
}
