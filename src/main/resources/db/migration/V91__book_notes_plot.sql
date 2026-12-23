-- Plot em aberto (22/12/2026): o autor marca uma nota como ponta solta ou contradição de propósito, que a história
-- ainda vai resolver. Enquanto estiver 'open', a revisão da IA sabe disso e não aponta como furo; 'resolved' volta
-- a valer na avaliação. Nulo: nota comum.
alter table manuscript.book_notes
    add column plot text check (plot in ('open', 'resolved'));

create index book_notes_open_plot_idx on manuscript.book_notes (book_id) where plot = 'open';
