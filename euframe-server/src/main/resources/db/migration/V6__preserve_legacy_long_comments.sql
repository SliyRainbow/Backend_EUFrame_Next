-- Keep the 2,000-character limit for new comments in the API and service layer.
-- The wider column preserves imported historical comments without truncation.
ALTER TABLE interaction.comment
    ALTER COLUMN content_text TYPE varchar(4000);
