-- Uma pasta por pessoa no bucket (01/12/2026): as chaves passam de <tipo>/<dono>/<arquivo> para
-- <dono>/<tipo>/<arquivo>. Troca as URLs e chaves guardadas em qualquer coluna de texto ou JSON (capas, galeria,
-- mapas, PDFs, vídeos, a fila de moderação, imagens dentro dos capítulos e na Estante). Os arquivos o
-- MediaLayoutMigration move ao subir a API. Rodar de novo não muda nada: o formato novo não casa com a expressão.
do $$
declare
    col record;
    pattern constant text :=
        '(avatars|covers|maps|gallery|videos|documents)/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/';
begin
    for col in
        select c.table_schema, c.table_name, c.column_name, c.data_type
          from information_schema.columns c
          join information_schema.tables t
            on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
         where c.data_type in ('text', 'character varying', 'jsonb', 'json')
           and c.table_schema not in ('pg_catalog', 'information_schema', 'public')
    loop
        execute format(
            'update %I.%I set %I = regexp_replace(%I::text, %L, %L, %L)::%s where %I::text ~ %L',
            col.table_schema, col.table_name, col.column_name, col.column_name,
            pattern, '\2/\1/', 'g',
            case col.data_type when 'character varying' then 'varchar' else col.data_type end,
            col.column_name, pattern);
    end loop;
end $$;
